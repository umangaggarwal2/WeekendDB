package org.umang.data.storage;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import org.umang.data.page.Page;

public class FilePageStore implements PageStore {

  private final FileChannel fileChannel;
  private long nextPageId;

  public FilePageStore(Path path) throws IOException {
    this.fileChannel = FileChannel.open(path, StandardOpenOption.READ, StandardOpenOption.WRITE,
        StandardOpenOption.CREATE);
    long fileSize = fileChannel.size();
    if (fileSize % Page.SIZE != 0) {
      throw new IOException(
          "Storage file size (" + fileSize + ") is not a multiple of page size (" + Page.SIZE
              + ")");
    }
    this.nextPageId = fileSize / Page.SIZE;
  }

  @Override
  public Page readPage(long pageId) throws IOException {
    long offset = pageId * Page.SIZE;
    if (offset + Page.SIZE > fileChannel.size()) {
      throw new IOException("Page " + pageId + " is past end of file");
    }
    ByteBuffer buffer = ByteBuffer.allocate(Page.SIZE);
    int totalRead = 0;
    while (totalRead < Page.SIZE) {
      int n = fileChannel.read(buffer, offset + totalRead);
      if (n < 0) {
        throw new IOException("Unexpected EOF reading page " + pageId);
      }
      totalRead += n;
    }
    return new Page(pageId, buffer);
  }

  @Override
  public void writePage(Page page) throws IOException {
    long offset = page.pageId() * Page.SIZE;
    ByteBuffer buffer = page.buffer().duplicate();
    buffer.position(0).limit(Page.SIZE);
    int totalWritten = 0;
    while (totalWritten < Page.SIZE) {
      int n = fileChannel.write(buffer, offset + totalWritten);
      if (n < 0) {
        throw new IOException("Failed write at offset " + offset);
      }
      totalWritten += n;
    }
    if (page.pageId() >= nextPageId) {
      nextPageId = page.pageId() + 1;
    }
  }

  @Override
  public long allocatePage() {
    return nextPageId++;
  }

  @Override
  public long pageCount() {
    return nextPageId;
  }

  public long fileSize() throws IOException {
    return fileChannel.size();
  }

  @Override
  public void sync() throws IOException {
    fileChannel.force(false);
  }

  @Override
  public void close() throws IOException {
    fileChannel.close();
  }
}
