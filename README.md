# keyvalDb

A single-file, page-based key-value storage engine in Java. Recent writes are buffered in an in-memory hash table (memtable) and flushed to a hash-indexed on-disk structure with chained overflow pages. The design is inspired by hash-table databases such as Kyoto Cabinet HashDB rather than LSM-tree stores.

## Features (current)

| Operation | Behavior |
|-----------|----------|
| `put(key, value)` | Writes to the memtable; may trigger a background flush when size or age thresholds are reached |
| `get(key)` | Reads memtable first, then walks the on-disk bucket chain |
| `delete(key)` | Inserts a tombstone in the memtable; on flush, removes the key from disk |
| `flush()` | Applies all memtable entries to disk (`insert` or `remove`), syncs, clears the memtable |
| `close()` | Flushes, marks a clean shutdown in the superblock, syncs, closes the file |

**Constraints (V1)**

- Single-threaded usage (no locking)
- Keys and values are `ByteBuffer` (binary blobs)
- One database file = one logical table
- Maximum encoded record size ≈ 4 KB (must fit in one slotted page after header and slot overhead)
- No write-ahead log, no crash recovery beyond a `cleanShutdown` flag
- No on-disk compaction; deleted slots are marked free but space is not reclaimed within a page

## Quick start

**Requirements:** Java 26+, Maven

```bash
mvn compile
```

Open a store programmatically:

```java
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import org.umang.data.engine.EngineConfig;
import org.umang.data.engine.StorageEngine;

Path dbPath = Path.of("/tmp/mydb.kv");

try (StorageEngine db = StorageEngine.open(dbPath)) {
  db.put(key("user:1"), value("alice"));
  db.get(key("user:1")).ifPresent(v ->
      System.out.println(StandardCharsets.UTF_8.decode(v)));
  db.delete(key("user:1"));
  db.flush();
}

static ByteBuffer key(String s) {
  return ByteBuffer.wrap(s.getBytes(StandardCharsets.UTF_8));
}

static ByteBuffer value(String s) {
  return ByteBuffer.wrap(s.getBytes(StandardCharsets.UTF_8));
}
```

Default configuration (`EngineConfig.defaults()`):

| Setting | Default | Purpose |
|---------|---------|---------|
| `numBuckets` | 1024 | Primary hash buckets (pages 1–1024) |
| `flushThresholdBytes` | 1 MiB | Memtable size that triggers flush |
| `maxFlushAgeMillis` | 5000 | Max time between flushes |

Custom config:

```java
EngineConfig config = new EngineConfig(2048, 512 * 1024, 10_000);
StorageEngine db = StorageEngine.open(dbPath, config);
```

## Architecture

```
┌─────────────────────────────────────────────────────────────┐
│                     KeyValueStore API                       │
│              StorageEngine (engine package)                 │
│   open · get · put · delete · flush · close                 │
└───────────────┬─────────────────────────┬───────────────────┘
                │                         │
        ┌───────▼────────┐        ┌───────▼────────┐
        │    MemTable     │        │   BucketChain   │
        │  (write buffer) │        │  (hash package) │
        │ HashMapMemTable │        │ find/insert/    │
        └───────┬────────┘        │     remove      │
                │ flush           └───────┬─────────┘
                │                         │
                └────────────┬────────────┘
                             │
                    ┌────────▼────────┐
                    │    PageStore     │
                    │  FilePageStore   │
                    └────────┬────────┘
                             │
                    ┌────────▼────────┐
                    │   Single .kv     │
                    │   file on disk   │
                    └──────────────────┘
```

### Read path (`get`)

1. Look up the key in the memtable.
2. If present and tombstoned → return empty (key was deleted, not yet flushed or deleted again after flush).
3. If present with a value → return it.
4. Otherwise → `BucketChain.find(key)` walks the hash bucket chain on disk.

### Write path (`put` / `delete`)

1. Validate record size (for `put`).
2. Write to the memtable only (no immediate disk write).
3. `checkAndFlush()` — flush if memtable byte size ≥ threshold **or** time since last flush ≥ `maxFlushAgeMillis`.

### Flush path

For each memtable entry:

- Tombstone → `BucketChain.remove(key)` (mark slot free on disk).
- Live value → `BucketChain.insert(key, value)` (remove old slot if any, append new record).

Then `pageStore.sync()`, clear memtable, update `lastFlushTimeMillis`.

### Close path

`flush()` → set `cleanShutdown = true` on page 0 → write superblock → `sync()` → close file channel.

## On-disk layout

The database is one file of fixed **4096-byte pages**. Page 0 is the superblock; pages 1..N are primary hash buckets; additional pages are overflow chains and dynamically allocated storage.

```
Page 0          Superblock (magic, version, numBuckets, cleanShutdown)
Page 1..N       Primary bucket pages (N = numBuckets)
Page N+1..      Overflow pages and future allocations (linked via nextPageId)
```

**Superblock (page 0)**

| Field | Description |
|-------|-------------|
| Magic `0x4B564442` ("KVDB") | File type identifier |
| Version | On-disk format version (currently 1) |
| `numBuckets` | Number of primary bucket pages |
| `cleanShutdown` | Set on graceful `close()`; cleared on `open()` |

**Slotted page** (bucket and overflow pages)

```
┌──────────────────────────────────────────────────┐
│ Page header (32 B): pageId, nextPageId, slotCount, │
│   freeSpaceStart, freeSpaceEnd, flags, checksum    │
├──────────────────────────────────────────────────┤
│ Slot directory (4 B per slot): offset, length     │
│   length == 0  →  slot is free (tombstone)       │
├──────────────────────────────────────────────────┤
│ Record area (grows downward from end of page)    │
│   encoded [keyLen][key][valueLen][value]         │
└──────────────────────────────────────────────────┘
```

**Hash indexing**

- `BucketFunction` maps `key.hashCode()` (masked non-negative) to a primary page id: `(hash % numBuckets) + 1`.
- Page 0 is never used as a bucket.
- Collisions and overflow: pages link via `nextPageId` in the header; `BucketChain` walks the chain.

**Record encoding** (`RecordCodec`)

```
[keyLen: uint16][key bytes][valueLen: uint16][value bytes]
```

## Package structure

```
org.umang.data
├── engine/          Orchestration, public API, configuration
│   ├── KeyValueStore.java
│   ├── StorageEngine.java
│   └── EngineConfig.java
├── buffer/          In-memory write buffer (memtable)
│   ├── MemTable.java
│   ├── HashMapMemTable.java
│   └── ValueEntry.java
├── page/            Fixed-size pages and slotted-page layout
│   ├── Page.java
│   ├── PageHeader.java
│   ├── Slot.java
│   └── SlottedPage.java
├── storage/         File I/O and superblock
│   ├── PageStore.java
│   ├── FilePageStore.java
│   └── Superblock.java
├── hash/            On-disk hash table operations
│   ├── BucketFunction.java
│   └── BucketChain.java
└── codec/           Record serialization
    ├── RecordCodec.java
    └── Record.java
```

| Package | Responsibility |
|---------|----------------|
| `engine` | Lifecycle, memtable + disk coordination, flush policy |
| `buffer` | Recent writes before persistence; tombstones for deletes |
| `page` | 4 KB page abstraction and slotted-page read/write |
| `storage` | `FileChannel` random access; superblock metadata |
| `hash` | Bucket resolution, chain walk, find/insert/remove |
| `codec` | Length-prefixed key/value encoding on disk |

## Component reference

### `StorageEngine`

Central coordinator. `open()` bootstraps a new file (superblock + empty bucket pages) or reopens an existing one (validates magic/version, sets `cleanShutdown = false`). Uses `BucketFunction` from the superblock’s `numBuckets` on existing files.

### `HashMapMemTable`

`HashMap` backing store with approximate `sizeBytes` for flush triggering. Deletes store `ValueEntry.tombstone()` instead of removing the key, so reads after delete-but-before-flush stay correct.

### `FilePageStore`

Reads/writes pages at `pageId * 4096`. `allocatePage()` appends new page ids at the end of the file. `sync()` calls `FileChannel.force(false)`.

### `BucketChain`

- `find` — walk chain, compare keys via `RecordCodec.extractKey`.
- `insert` — `remove(key)` then find or allocate a page with enough space, `appendRecord`, write page.
- `remove` — find slot, `markSlotFree` (length = 0), write page.

### `SlottedPage`

Appends records from the high end of the page; slot directory grows from the header downward. Free slots are not compacted in V1.

## Limits

| Limit | Value | Reason |
|-------|-------|--------|
| Page size | 4096 bytes | Fixed `Page.SIZE` |
| Max record (encoded) | `4096 - 32 - 4` = **4060 bytes** | Must fit in one page with header + one new slot |
| Slot offset/length | 16-bit fields | `short` in slot directory |
| Primary buckets | Configured at create time | Stored in superblock; not resized in V1 |

## Known gaps (not implemented)

- Page checksum validation (field exists, unused)
- WAL and redo recovery
- Multi-threaded access
- Block cache for hot pages
- In-page compaction / space reclamation
- Iteration (`scan`) over keys
- `cleanShutdown` recovery policy (flag is written; engine does not yet refuse or repair on dirty open)

## Design decisions

Architectural choices, alternatives considered, and rationale are documented in [ADR.md](ADR.md).

## Build

```bash
mvn compile
mvn -q exec:java -Dexec.mainClass="org.umang.data.Main"   # if Main is wired for a demo
```

## License

Educational / learning project.
