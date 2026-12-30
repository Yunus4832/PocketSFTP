package dev.yunus.pocket;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.*;
import java.nio.file.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class StorageTest {
  static class Provider extends ExactNames<Integer> {
    int id;
    String name = "original";
    boolean mismatch, failRead, failRestore;

    @Override
    String displayName(Integer document) throws IOException {
      assert document == id;
      if (failRead && id == 1)
        throw new IOException("query failed");
      return name;
    }

    @Override
    Integer rename(Integer document, String requested) throws IOException {
      assert document == id;
      if (failRestore && id == 1)
        throw new IOException("restore failed");
      name = (mismatch && id == 0) ? requested + " (1)" : requested;
      return ++id;
    }
  }

  interface Action {
    void run() throws IOException;
  }

  private static IOException failure(Action action) {
    try {
      action.run();
      throw new AssertionError("expected IOException");
    } catch (IOException expected) {
      return expected;
    }
  }

  static void names() throws IOException {
    Provider p = new Provider();
    for (String invalid : new String[] {"", ".", "..", "a:b", "x/y", "a?", "a\\b", "中".repeat(86)})
      failure(() -> p.renameExact(0, invalid));
    assert p.id == 0;
    assert p.renameExact(0, "文档.txt") == 1;
    failure(() -> p.verify(1, "wrong"));
    failure(() -> p.verify(null, "missing"));

    for (boolean queryFailure : new boolean[] {true, false}) {
      Provider mock = new Provider();
      mock.failRead = queryFailure;
      mock.mismatch = !queryFailure;
      failure(() -> mock.renameExact(0, "new"));
      assert mock.id == 2 && mock.name.equals("original");
    }
    Provider broken = new Provider();
    broken.mismatch = broken.failRestore = true;
    assert failure(() -> broken.renameExact(0, "new")).getSuppressed().length == 1;
  }

  static void channels(Path path) throws IOException {
    AtomicInteger closes = new AtomicInteger();
    try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "rw")) {
      FileChannel output = new FileOutputStream(file.getFD()).getChannel();
      FileChannel input = new FileInputStream(file.getFD()).getChannel();
      DocumentChannel mixed =
          new DocumentChannel(output, input, file::setLength, c -> closes.incrementAndGet());
      try (DocumentChannel ch = mixed) {
        ch.write(ByteBuffer.wrap(new byte[] {5, 8, 13}));
        ByteBuffer buf = ByteBuffer.allocate(1);
        assert ch.position(1).read(buf) == 1;
        assert buf.get(0) == 8 && ch.position() == 2;
        ch.write(ByteBuffer.wrap(new byte[] {21}));
        assert ch.read(buf.clear()) == -1;
        assert ch.position(2).read(buf.clear()) == 1 && buf.get(0) == 21;
        assert ch.truncate(12).size() == 12;
        assert ch.truncate(1).size() == 1;
      }
      mixed.close();
      assert !input.isOpen() && !output.isOpen() && closes.get() == 1;
      assert failure(() -> mixed.truncate(0)) instanceof ClosedChannelException;
    }
    try (FileChannel input = FileChannel.open(path);
        DocumentChannel ch = new DocumentChannel(input, input, null, c -> {})) {
      try {
        ch.truncate(0);
        throw new AssertionError();
      } catch (NonWritableChannelException expected) {
        assert ch.size() == 1;
      }
    }
  }

  public static void main(String[] args) throws IOException {
    names();
    Path path = Files.createTempFile("pocket", ".test");
    try {
      channels(path);
    } finally {
      Files.delete(path);
    }
    System.out.println("Name validation, rollback and channel tests passed");
  }
}
