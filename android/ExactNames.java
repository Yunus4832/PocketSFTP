package dev.yunus.pocket;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemException;

// A provider can silently sanitize a name or allocate a numbered alternative.
// Keep the returned URI for compensation, never look up a guessed replacement.
abstract class ExactNames<T> {
  abstract String displayName(T document) throws IOException;
  abstract T rename(T document, String name) throws IOException;

  static void validateNew(String name) throws IOException {
    if (name.isEmpty() || name.equals(".") || name.equals("..")
        || name.getBytes(StandardCharsets.UTF_8).length > 255)
      throw new FileSystemException(name, null, "Invalid document name");
    for (int i = 0; i < name.length(); i++) {
      char c = name.charAt(i);
      if (c < 32 || c == 127 || "\"*/:<>?\\|".indexOf(c) >= 0)
        throw new FileSystemException(name, null, "Unsupported document name");
    }
  }

  T verify(T document, String expected) throws IOException {
    if (document == null || !expected.equals(displayName(document)))
      throw new IOException("Provider did not preserve the requested name: " + expected);
    return document;
  }

  T renameExact(T source, String target) throws IOException {
    validateNew(target);
    String original = displayName(source);
    T changed = rename(source, target);
    if (changed == null)
      throw new IOException("Rename failed");
    try {
      return verify(changed, target);
    } catch (IOException | RuntimeException error) {
      try {
        verify(rename(changed, original), original);
      } catch (IOException | RuntimeException restore) {
        error.addSuppressed(restore);
      }
      throw error;
    }
  }
}
