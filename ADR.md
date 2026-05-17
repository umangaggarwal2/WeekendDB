# Architecture Decision Records (ADR)

This document records significant design decisions for **keyvalDb**, including alternatives considered and why a particular option was chosen. Decisions are listed in roughly chronological order of how they shaped the implementation.

---

## ADR-001: Hash-indexed in-place store vs LSM-tree

**Status:** Accepted

**Context:** We need an on-disk structure for key-value lookup. Two common families are LSM-trees (append-only sorted runs + compaction) and hash-indexed stores (direct bucket placement, in-place or chained updates).

**Options:**

| Option | Pros | Cons |
|--------|------|------|
| **LSM-tree** | Excellent write throughput, range scans, mature ecosystem (RocksDB-style) | Compaction complexity, read amplification, tombstones on disk until compaction |
| **Hash-indexed, in-place (Kyoto HashDB style)** | O(1) expected lookup, file layout *is* the index, simpler mental model for learning | Poor range scans, fragmentation, collision handling needed |
| **Separate on-disk index + heap file** | Flexible | Extra structure to maintain; more moving parts |

**Decision:** Hash-indexed store with primary bucket pages and chained overflow. No separate index file—the hash function computes the page id directly.

**Consequences:**

- No SSTables, no merge compaction in V1.
- Deletes on disk are slot-level frees, not append-only tombstone records.
- Memtable still uses logical tombstones (see ADR-004) because writes are buffered before flush.

---

## ADR-002: One file per logical table

**Status:** Accepted

**Context:** How to map “database / table” to storage.

**Options:**

| Option | Description |
|--------|-------------|
| **One file = one table** | Superblock + all bucket/overflow pages in a single file |
| Directory per table with multiple segment files | Common in larger systems |
| Single global log + index | WAL-centric designs |

**Decision:** One `.kv` file holds superblock (page 0), all primary buckets, and all overflow pages. `FilePageStore` addresses pages by `pageId * PAGE_SIZE`.

**Consequences:**

- Opening a path opens one namespace; no multi-table catalog in V1.
- Backup = copy the file. Corruption affects the whole table.

---

## ADR-003: Fixed 4 KB pages and slotted-page format

**Status:** Accepted

**Context:** Variable-length records need a page layout that supports insert and lookup without scanning the whole file.

**Options:**

| Option | Description |
|--------|-------------|
| **Slotted page** | Header + slot directory + record heap; O(slots per page) lookup |
| Append-only log within page | Simple writes; deletion/compaction harder |
| Fixed-size records only | Simple but inflexible key/value sizes |

**Decision:** 4096-byte pages (`Page.SIZE`). Each data page is a `SlottedPage`: 32-byte header, 4-byte slots `(offset, length)`, records packed from the end of the page toward the header.

**Consequences:**

- Record size capped at roughly one page minus header and slot overhead (~4060 bytes encoded).
- Slot `length == 0` means free (soft delete).
- `freeSpaceStart` / `freeSpaceEnd` track the gap between directory and records.
- Checksum field reserved in header but not validated yet.

---

## ADR-004: Memtable as write buffer (not read cache)

**Status:** Accepted

**Context:** Where to hold recent writes before disk persistence.

**Options:**

| Option | Role |
|--------|------|
| **Write buffer only** | Absorb puts/deletes; flush to disk; cleared after flush |
| **Read-through cache (LRU)** | Speed up reads; retain entries after flush |
| **Both combined** | Possible but mixes policies |

**Decision:** `MemTable` is a write buffer. After flush, entries are cleared. Reads go memtable → disk; there is no separate block cache in V1.

**Consequences:**

- After flush, a read hits disk even for recently written keys (until written again).
- A future **block cache** layer would sit below the engine API and above `PageStore`, independent of the memtable.

---

## ADR-005: Tombstones in the memtable only

**Status:** Accepted

**Context:** `delete(key)` must be visible to `get(key)` before flush, and must not “resurrect” an older on-disk value after flush.

**Options:**

| Option | Behavior |
|--------|----------|
| **Remove key from memtable on delete** | `get` after delete may read stale disk value until flush |
| **Tombstone in memtable** | `get` returns miss; flush calls `BucketChain.remove` |
| **Tombstone on disk** | Needed for LSM; extra records until compaction |

**Decision:** `ValueEntry.tombstone()` in `HashMapMemTable`. On flush, tombstones become `BucketChain.remove` (mark slot free). On disk, no persistent delete marker—physical delete is in-place slot free.

**Consequences:**

- Correctness for delete-then-get and delete-then-flush without a WAL depends on flush applying removes.
- No resurrection bug for this architecture family.

---

## ADR-006: Chained overflow pages for collisions

**Status:** Accepted

**Context:** A primary bucket page can fill up or hash many keys to the same bucket.

**Options:**

| Option | Description |
|--------|-------------|
| **Chained overflow pages** | `nextPageId` links pages; walk chain on lookup/insert |
| Linear probing within file | Clustering; harder with page boundaries |
| Extendible hashing / directory doubling | Fewer chains; more complex metadata |
| Rehash entire table on grow | Simple conceptually; expensive |

**Decision:** Each `SlottedPage` has `nextPageId`. On insert, walk until a page has enough `freeSpace` or allocate a new page and link it.

**Consequences:**

- Worst-case lookup O(chain length); chains should stay short with enough buckets.
- Overflow pages are allocated from the end of the file via `PageStore.allocatePage()`.

---

## ADR-007: Overwrite semantics via remove-then-append

**Status:** Accepted

**Context:** Updating an existing key must not leave duplicate records in the bucket chain.

**Options:**

| Option | Description |
|--------|-------------|
| **Single-pass insert** (find old slot + find space in one walk) | Fewer page reads on overwrite |
| **`remove(key)` then append** | Clear semantics: put = delete + insert; may walk chain twice |
| **Update slot in place** | Only if new value fits in same bytes |

**Decision:** `BucketChain.insert` calls `remove(key)`, then `findOrAllocateInsertPage`, then `appendRecord`.

**Consequences:**

- Code matches the map abstraction (`put` overwrites).
- Extra I/O on overwrite accepted for V1 clarity; optimizable later with a single-pass path or page cache.

---

## ADR-008: `BucketChain` lives in the `hash` package

**Status:** Accepted (revisited)

**Context:** `BucketChain` performs overwrite handling (`remove` before append), which can feel like “engine policy.”

**Options:**

| Placement | Argument |
|-----------|----------|
| **`hash` package** | Chain walk, slot find, overflow allocation are hash-table mechanics |
| **`engine` package** | Co-locate everything `StorageEngine` calls |

**Decision:** Keep `BucketChain` in `hash` alongside `BucketFunction`. Overwrite is standard hash-map `put` semantics, not flush/memtable/lifecycle policy.

**Consequences:**

- `StorageEngine` depends on `hash` but does not know about pages or slots.
- Engine policy (when to flush, tombstones) stays in `engine`; bucket operations stay in `hash`.

---

## ADR-009: Flush triggers — size and age

**Status:** Accepted

**Context:** Flushing only when the memtable is full risks losing recent writes on crash and keeps deletes invisible on disk for too long.

**Options:**

| Trigger | Description |
|---------|-------------|
| Size only | Simple; unbounded time between flushes under light load |
| **Size + max age** | `flushThresholdBytes` OR `maxFlushAgeMillis` since last successful flush |
| Background thread | True periodic flush without waiting for a write |
| WAL + async flush | Durability without frequent full flush |

**Decision:** Lazy check in `checkAndFlush()` on `put`/`delete`: compare `memTable.sizeBytes()` and elapsed time since `lastFlushTimeMillis` (updated only at end of `flush()`).

**Consequences:**

- No extra thread in V1; time-based flush only runs when the application writes.
- `lastFlushTimeMillis` must not be updated on failed or skipped flush checks (only in `flush()`).

---

## ADR-010: `ByteBuffer` keys and values

**Status:** Accepted

**Context:** Type for keys and values at the API boundary.

**Options:**

| Type | Pros | Cons |
|------|------|------|
| **`ByteBuffer`** | Zero-copy slices, binary-safe, matches on-disk bytes | Caller must manage position/limit; `equals` compares content for duplicate keys |
| `byte[]` | Familiar | Copying; less explicit slicing |
| `String` | Ergonomic | Encoding ambiguity |

**Decision:** Public API uses `ByteBuffer`. Memtable stores `key.asReadOnlyBuffer()`. Codec uses `duplicate()` for encode/decode.

**Consequences:**

- Callers should use `wrap` or `asReadOnlyBuffer` consistently.
- `ByteBuffer.equals` compares remaining bytes, not identity—appropriate for key comparison in buckets.

---

## ADR-011: No write-ahead log in V1

**Status:** Accepted

**Context:** Durability vs implementation complexity.

**Options:**

| Approach | Durability |
|----------|------------|
| **Memtable + periodic `sync`** | Recent writes lost if process crashes before flush |
| WAL + memtable | Replay redo on startup |
| Always sync on put | Durable but slow |

**Decision:** No WAL. `FilePageStore.sync()` after flush and on close. Superblock `cleanShutdown` flag records graceful close but full recovery logic is not implemented.

**Consequences:**

- Crash may leave `cleanShutdown = false` and a partial memtable not on disk.
- Future ADR should define recovery: replay WAL, or refuse open, or scan/repair.

---

## ADR-012: Single-threaded engine (V1)

**Status:** Accepted

**Context:** Concurrency model for first working version.

**Options:**

| Model | Description |
|-------|-------------|
| **Single-threaded** | No locks; caller serializes access |
| One big lock | Simple multi-threaded API |
| Per-bucket locking | Higher throughput; deadlock care |

**Decision:** No synchronization. `StorageEngine`, `HashMapMemTable`, and `FilePageStore` assume one thread.

**Consequences:**

- Document thread-safety as “not safe for concurrent use.”
- Future work: lock ordering, immutable flushed pages, or MVCC.

---

## ADR-013: Record codec — length-prefixed binary

**Status:** Accepted

**Context:** Serialization format for records inside slotted pages.

**Options:**

| Format | Notes |
|--------|-------|
| **uint16 keyLen + key + uint16 valueLen + value** | Simple; max lengths implied by page size |
| Protobuf / MessagePack | Flexible; heavier dependency and CPU |
| Null-terminated strings | Not binary-safe |

**Decision:** `RecordCodec` with 2-byte big-endian lengths (`getShort() & 0xFFFF` on decode). `extractKey` avoids decoding values during chain scans.

**Consequences:**

- Keys and values per record limited to 65535 bytes in theory; engine enforces stricter page limit.
- Stateless codec; `Record` is a simple pair holder in `codec` package (not generic).

---

## ADR-014: Primary bucket count fixed at file creation

**Status:** Accepted

**Context:** How many primary pages to allocate and how hash maps to pages.

**Options:**

| Approach | Description |
|----------|-------------|
| **Fixed `numBuckets` in superblock** | Allocated at create; `BucketFunction` uses stored value on reopen |
| Dynamic resize | Rehash all records; complex |
| Config override on open | Risk of mismatch with on-disk superblock |

**Decision:** `EngineConfig.numBuckets()` used only when creating a new file. Existing files use `superblock.numBuckets()`.

**Consequences:**

- Load factor depends on key count vs `numBuckets`; too few buckets → longer chains.
- Changing bucket count requires a migration tool (not in V1).

---

## ADR-015: Soft delete on disk (no compaction)

**Status:** Accepted

**Context:** How `BucketChain.remove` frees space.

**Options:**

| Approach | Effect |
|----------|--------|
| **`markSlotFree` (length = 0)** | Slot skipped on read; record bytes remain until overwritten |
| Compact slot directory | Reclaim space within page; more complex |
| Tombstone record on disk | Needed for append-only stores |

**Decision:** Set slot length to 0. Header `slotCount` unchanged; no shifting of slots or records in V1.

**Consequences:**

- Pages can fill with “holes”; `freeSpace()` does not account for free slots until compaction exists.
- `insert` only checks contiguous `freeSpace`, not reclaimable space in free slots—documented as future compaction work.

---

## ADR-016: `KeyValueStore` as the public interface

**Status:** Accepted

**Context:** Boundary between library users and internals.

**Decision:** `KeyValueStore` interface in `engine` with `Optional<ByteBuffer> get`, `put`, `delete`, `flush`, `close`. `StorageEngine` is the sole implementation.

**Consequences:**

- Tests and demos depend on the interface, not concrete page types.
- Return type `Optional` for missing keys (including deleted).

---

## ADR-017: Package naming — `buffer` for memtable

**Status:** Accepted

**Context:** Original sketch used `memtable` package name.

**Decision:** Implemented package is `org.umang.data.buffer` with `MemTable`, `HashMapMemTable`, `ValueEntry`.

**Consequences:**

- README and diagrams refer to “memtable” conceptually; code imports `buffer.*`.

---

## Template for future ADRs

```markdown
## ADR-NNN: Title

**Status:** Proposed | Accepted | Superseded

**Context:** …

**Options:** …

**Decision:** …

**Consequences:** …
```

### Likely next decisions

- **ADR-018:** WAL and crash recovery policy
- **ADR-019:** Block cache placement and eviction
- **ADR-020:** In-page compaction algorithm
- **ADR-021:** Checksum / corruption detection on read
