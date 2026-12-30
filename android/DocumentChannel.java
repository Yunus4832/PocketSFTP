package dev.yunus.pocket;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.*;
import java.util.function.Consumer;

// Both descriptors refer to the same open file description, including the seek position.
final class DocumentChannel implements SeekableByteChannel {
  interface Resize {
    void apply(long length) throws IOException;
  }

  private final FileChannel primary, reader;
  private boolean closed;
  private final Resize resize;
  private final Consumer<DocumentChannel> unregister;

  DocumentChannel(FileChannel primary, FileChannel reader, Resize resize,
      Consumer<DocumentChannel> unregister) {
    this.primary = primary;
    this.reader = reader;
    this.resize = resize;
    this.unregister = unregister;
  }

  @Override
  public int read(ByteBuffer buf) throws IOException {
    return reader.read(buf);
  }

  @Override
  public int write(ByteBuffer buf) throws IOException {
    return primary.write(buf);
  }

  @Override
  public long size() throws IOException {
    return primary.size();
  }

  @Override
  public long position() throws IOException {
    return primary.position();
  }

  @Override
  public SeekableByteChannel position(long pos) throws IOException {
    primary.position(pos);
    return this;
  }

  @Override
  public SeekableByteChannel truncate(long length) throws IOException {
    if (!isOpen())
      throw new ClosedChannelException();
    if (resize == null)
      throw new NonWritableChannelException();
    if (length < 0)
      throw new IllegalArgumentException();
    resize.apply(length);
    return this;
  }

  @Override
  public boolean isOpen() {
    return primary.isOpen();
  }

  @Override
  public synchronized void close() throws IOException {
    if (closed)
      return;
    closed = true;
    try {
      primary.close();
    } finally {
      try {
        if (reader != primary)
          reader.close();
      } finally {
        unregister.accept(this);
      }
    }
  }
}
