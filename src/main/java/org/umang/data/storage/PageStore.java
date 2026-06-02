package org.umang.data.storage;

import java.io.IOException;
import org.umang.data.page.Page;

public interface PageStore extends AutoCloseable {

  Page readPage(long pageId) throws IOException;
  void writePage(Page page) throws IOException;
  long allocatePage();
  long pageCount();
  long fileSize() throws IOException;
  void sync() throws IOException;

  @Override
  void close() throws IOException;
}
