package dev.yunus.pocket;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.util.LruCache;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.*;
import java.util.*;

final class Tree implements Closeable {
    private static final long DIRECTORY_TTL_MS = 2_000;
    private static final int MAX_CACHED_DIRECTORIES = 256;

    private final ContentResolver resolver;
    private final Uri tree;
    private final Set<FileChannel> handles = new HashSet<>();
    private boolean closed;
    // Yazi reserves a name with EXCL, closes it, then opens it again for transfer.
    private final Map<String, Long> reserved = new HashMap<>();
    private final boolean manage;
    // Track active uploads so parallel SFTP chunks can reopen a new file.
    private final Map<FileChannel, String> uploads = new HashMap<>();
    // Short-lived directory references are only for STAT and READDIR.
    // OPEN and all mutations still walk the granted tree independently.
    private static final class DocumentInfo {
        final Uri uri;
        final SafProvider.Attr attr;
        final long expires = SystemClock.elapsedRealtime() + DIRECTORY_TTL_MS;
        DocumentInfo(Uri uri, SafProvider.Attr attr) {
            this.uri = uri;
            this.attr = attr;
        }
    }
    private final LruCache<String, DocumentInfo> directories = new LruCache<>(MAX_CACHED_DIRECTORIES);
    private static final String[] LOOKUP = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME};
    private static final String[] FIELDS = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
        Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED};

    Tree(ContentResolver resolver, Uri tree, boolean manage) {
        this.manage = manage;
        this.resolver = resolver;
        this.tree = tree;
    }

    private Uri document(String id) {
        return DocumentsContract.buildDocumentUriUsingTree(tree, id);
    }

    private static SafProvider.Attr attributes(Cursor row) {
        return new SafProvider.Attr(
            Document.MIME_TYPE_DIR.equals(row.getString(2)), row.getLong(3), row.getLong(4));
    }

    private DocumentInfo cachedDirectory(String path) {
        DocumentInfo info = directories.get(path);
        return info != null && SystemClock.elapsedRealtime() < info.expires ? info : null;
    }

    private DocumentInfo lookup(String path) throws IOException {
        if (closed)
            throw new ClosedFileSystemException();
        if (!path.startsWith("/"))
            throw new AccessDeniedException(path);
        DocumentInfo hit = cachedDirectory(path);
        if (hit != null)
            return hit;
        // Start at the nearest known parent. Only a directory listing
        // needs every child's attributes; point lookups just need IDs.
        int slash = path.lastIndexOf('/');
        Uri dir = resolve("/");
        while (slash > 0) {
            DocumentInfo parent = cachedDirectory(path.substring(0, slash));
            if (parent != null) {
                dir = parent.uri;
                break;
            }
            slash = path.lastIndexOf('/', slash - 1);
        }
        if (!path.equals("/")) {
            for (String part : path.substring(slash + 1).split("/", -1)) {
                dir = child(dir, part);
                if (dir == null)
                    throw new NoSuchFileException(path);
            }
        }
        try (Cursor c = query(dir)) {
            if (!c.moveToFirst())
                throw new NoSuchFileException(path);
            DocumentInfo result = new DocumentInfo(dir, attributes(c));
            if (result.attr.dir)
                directories.put(path, result);
            return result;
        }
    }

    synchronized SafProvider.Attr stat(String path) throws IOException {
        return lookup(path).attr;
    }

    synchronized Map<String, SafProvider.Attr> list(String path) throws IOException {
        Map<String, SafProvider.Attr> entries = new LinkedHashMap<>();
        String prefix = path.equals("/") ? "/" : path + "/";
        try (Cursor c = query(children(lookup(path).uri))) {
            while (c.moveToNext()) {
                String name = c.getString(1);
                if (name == null || name.isEmpty() || name.contains("/") || name.equals(".")
                    || name.equals("..") || name.indexOf(0) >= 0)
                    continue;
                SafProvider.Attr attr = attributes(c);
                if (entries.putIfAbsent(name, attr) == null && attr.dir)
                    directories.put(prefix + name, new DocumentInfo(document(c.getString(0)), attr));
            }
        }
        return entries;
    }

    private Cursor query(Uri uri) throws IOException {
        return query(uri, FIELDS);
    }

    private Cursor query(Uri uri, String[] fields) throws IOException {
        Cursor cursor = resolver.query(uri, fields, null, null, null);
        if (cursor == null)
            throw new IOException();
        return cursor;
    }

    private Uri children(Uri dir) {
        return DocumentsContract.buildChildDocumentsUriUsingTree(
            tree, DocumentsContract.getDocumentId(dir));
    }

    // Resolve display names one level at a time. Never accept document IDs from clients.
    private static void validate(String name) throws IOException {
        if (name.isEmpty() || name.equals(".") || name.equals("..") || name.indexOf(0) >= 0)
            throw new AccessDeniedException(name);
    }

    private Uri child(Uri parent, String name) throws IOException {
        validate(name);
        try (Cursor c = query(children(parent), LOOKUP)) {
            while (c.moveToNext())
                if (name.equals(c.getString(1)))
                    return document(c.getString(0));
        }
        return null;
    }

    private Uri resolve(String path) throws IOException {
        if (closed)
            throw new ClosedFileSystemException();
        Uri dir = document(DocumentsContract.getTreeDocumentId(tree));
        if (path.equals("/"))
            return dir;
        if (!path.startsWith("/"))
            throw new AccessDeniedException(path);
        for (String part : path.substring(1).split("/", -1)) {
            dir = child(dir, part);
            if (dir == null)
                throw new NoSuchFileException(path);
        }
        return dir;
    }

    private void requireManage() throws IOException {
        if (!manage)
            throw new AccessDeniedException("Modification disabled");
    }

    private static String name(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }

    private Uri parent(String path) throws IOException {
        int slash = path.lastIndexOf('/');
        if (slash < 0 || path.equals("/"))
            throw new SecurityException();
        return resolve(slash == 0 ? "/" : path.substring(0, slash));
    }

    private boolean directory(Uri uri) throws IOException {
        try (Cursor c = query(uri)) {
            if (!c.moveToFirst())
                throw new FileNotFoundException();
            return Document.MIME_TYPE_DIR.equals(c.getString(2));
        }
    }

    synchronized void remove(String path) throws IOException {
        directories.evictAll();
        // Yazi probes nonexistent destinations with REMOVE before creating.
        if (path.equals("/"))
            throw new AccessDeniedException(path);
        Uri uri = resolve(path);
        requireManage();
        if (directory(uri)) {
            // SAF can recursively delete a tree; SFTP rmdir only accepts empty directories.
            try (Cursor c = query(children(uri))) {
                if (c.moveToFirst())
                    throw new IOException();
            }
        }
        if (!DocumentsContract.deleteDocument(resolver, uri))
            throw new IOException();
    }

    private Uri renameExact(Uri uri, String label) throws IOException {
        Uri renamed = DocumentsContract.renameDocument(resolver, uri, label);
        if (renamed == null)
            throw new IOException();
        try (Cursor c = query(renamed)) {
            if (!c.moveToFirst() || !label.equals(c.getString(1)))
                throw new IOException();
        }
        return renamed;
    }

    synchronized void rename(String from, String to, boolean replace) throws IOException {
        directories.evictAll();
        requireManage();
        if (from.equals("/") || to.equals("/"))
            throw new AccessDeniedException(from);
        Uri src = resolve(from);
        if (from.equals(to))
            return;
        Uri oldParent = parent(from), newParent = parent(to);
        String label = name(to);
        Uri existing = child(newParent, label);
        if (!oldParent.equals(newParent)) {
            if (existing != null || !name(from).equals(label) || to.startsWith(from + "/"))
                throw new IOException();
            if (DocumentsContract.moveDocument(resolver, src, oldParent, newParent) == null)
                throw new IOException();
            return;
        }
        if (existing == null) {
            renameExact(src, label);
            return;
        }
        if (!replace || directory(src) || directory(existing))
            throw new IOException();
        // SAF has no atomic replace. Keep the original until the new name is confirmed.
        Uri backup = renameExact(existing, ".pocket-" + UUID.randomUUID() + ".bak");
        try {
            renameExact(src, label);
        } catch (IOException | RuntimeException e) {
            try {
                renameExact(backup, label);
            } catch (Exception restore) {
                e.addSuppressed(restore);
            }
            throw e;
        }
        if (!DocumentsContract.deleteDocument(resolver, backup))
            throw new IOException();
    }

    synchronized void mkdir(String path) throws IOException {
        directories.evictAll();
        if (path.equals("/"))
            throw new FileAlreadyExistsException(path);
        Uri dir = parent(path);
        if (child(dir, name(path)) != null)
            throw new FileAlreadyExistsException(path);
        if (DocumentsContract.createDocument(resolver, dir, Document.MIME_TYPE_DIR, name(path)) == null)
            throw new IOException("Cannot create directory");
    }

    private Uri writeTarget(String path, boolean create, boolean exclusive, boolean truncate)
        throws IOException {
        Uri dir = parent(path);
        Uri target = child(dir, name(path));
        if (target == null) {
            if (!create)
                throw new NoSuchFileException(path);
            directories.evictAll();
            Uri fresh =
                DocumentsContract.createDocument(resolver, dir, "application/octet-stream", name(path));
            if (fresh == null)
                throw new IOException("Cannot create file");
            if (!manage && exclusive) {
                long now = SystemClock.elapsedRealtime();
                reserved.values().removeIf(until -> until <= now);
                reserved.put(DocumentsContract.getDocumentId(fresh), now + 60000);
            }
            return fresh;
        }
        if (exclusive)
            throw new FileAlreadyExistsException(path);
        if (directory(target))
            throw new AccessDeniedException(path);
        String key = DocumentsContract.getDocumentId(target);
        if (!manage && (!uploads.containsValue(key) || truncate)) {
            Long until = reserved.remove(key);
            if (until == null || until <= SystemClock.elapsedRealtime())
                throw new AccessDeniedException(path);
        }
        return target;
    }

    synchronized SeekableByteChannel open(String path, Set<? extends OpenOption> options)
        throws IOException {
        if (closed)
            throw new ClosedFileSystemException();
        if (handles.size() >= 64)
            throw new IOException("Too many open files");
        if (path.equals("/"))
            throw new AccessDeniedException(path);
        if (options.contains(StandardOpenOption.APPEND)
            || options.contains(StandardOpenOption.DELETE_ON_CLOSE))
            throw new UnsupportedOperationException();
        boolean write = options.contains(StandardOpenOption.WRITE);
        boolean exclusive = options.contains(StandardOpenOption.CREATE_NEW);
        boolean truncate = options.contains(StandardOpenOption.TRUNCATE_EXISTING);
        Uri uri = write ? writeTarget(path, exclusive || options.contains(StandardOpenOption.CREATE),
                              exclusive, truncate)
                        : resolve(path);
        String id = DocumentsContract.getDocumentId(uri);
        ParcelFileDescriptor fd =
            resolver.openFileDescriptor(uri, write ? (manage && truncate ? "rwt" : "rw") : "r");
        if (fd == null)
            throw new IOException("Cannot open file");
        if (write && !manage && !uploads.containsValue(id) && fd.getStatSize() != 0) {
            fd.close();
            throw new AccessDeniedException(path);
        }
        FileChannel fc = write ? new ParcelFileDescriptor.AutoCloseOutputStream(fd).getChannel()
                               : new ParcelFileDescriptor.AutoCloseInputStream(fd).getChannel();
        handles.add(fc);
        if (write)
            uploads.put(fc, id);
        return new SeekableByteChannel() {
            public int read(ByteBuffer buf) throws IOException {
                return fc.read(buf);
            }
            public int write(ByteBuffer buf) throws IOException {
                return fc.write(buf);
            }
            public long size() throws IOException {
                return fc.size();
            }
            public long position() throws IOException {
                return fc.position();
            }
            public SeekableByteChannel position(long pos) throws IOException {
                fc.position(pos);
                return this;
            }
            public SeekableByteChannel truncate(long length) throws IOException {
                if (!write)
                    throw new java.nio.channels.NonWritableChannelException();
                if (length < 0)
                    throw new IllegalArgumentException();
                // SFTP SETSTAT can extend a file, unlike FileChannel.truncate.
                try {
                    android.system.Os.ftruncate(fd.getFileDescriptor(), length);
                } catch (android.system.ErrnoException ex) {
                    throw new IOException(ex);
                }
                return this;
            }
            public boolean isOpen() {
                return fc.isOpen();
            }
            public void close() throws IOException {
                synchronized (Tree.this) {
                    handles.remove(fc);
                    uploads.remove(fc);
                    fc.close();
                }
            }
        };
    }

    public synchronized void close() {
        directories.evictAll();
        closed = true;
        for (FileChannel channel : handles) try {
                channel.close();
            } catch (IOException ignored) {
            }
        handles.clear();
        uploads.clear();
        reserved.clear();
    }
}
