package dev.yunus.pocket;

import java.io.*;
import java.net.URI;
import java.nio.channels.*;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.nio.file.spi.FileSystemProvider;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.apache.sshd.common.file.FileSystemFactory;
import org.apache.sshd.common.file.util.*;
import org.apache.sshd.common.session.SessionContext;
import org.apache.sshd.common.util.io.functors.IOFunction;
import org.apache.sshd.sftp.client.SftpClient;
import org.apache.sshd.sftp.client.fs.WithFileAttributeCache;
import org.apache.sshd.sftp.common.SftpConstants;
import org.apache.sshd.sftp.server.UnixDateFormat;

// MINA uses java.nio.file.Files directly for metadata, so an accessor alone
// cannot isolate its paths from the Android process's own filesystem.
final class SafProvider extends FileSystemProvider implements FileSystemFactory {
    private final Tree tree;
    SafProvider(Tree tree) {
        this.tree = tree;
    }
    static final class Folder extends BaseFileSystem<Node> {
        Folder(SafProvider p) {
            super(p);
        }
        protected Node create(String root, List<String> names) {
            return new Node(this, root, names);
        }
        public boolean isOpen() {
            return true;
        }
        public void close() {}
        public Set<String> supportedFileAttributeViews() {
            return Collections.singleton("basic");
        }
        public UserPrincipalLookupService getUserPrincipalLookupService() {
            throw new UnsupportedOperationException();
        }
    }
    static final class Node extends BasePath<Node, Folder> implements WithFileAttributeCache {
        private SftpClient.Attributes listed;
        private int cacheDepth;
        private Attr current;

        Node(Folder fs, String root, List<String> names) {
            super(fs, root, names);
        }

        // MINA checks existence, type and permissions in separate calls.
        // Reuse a regular file's metadata only within one SFTP operation.
        @Override
        public synchronized<T> T withAttributeCache(IOFunction<Path, T> operation) throws IOException {
            cacheDepth++;
            try {
                return operation.apply(this);
            } finally {
                if (--cacheDepth == 0)
                    current = null;
            }
        }

        @Override
        public SftpClient.Attributes getAttributes() {
            return listed;
        }
        @Override
        public void setAttributes(SftpClient.Attributes attrs) {
            listed = attrs;
        }

        synchronized Attr metadata(Tree tree, String path) throws IOException {
            if (cacheDepth == 0)
                return tree.stat(path);
            if (current == null)
                current = tree.stat(path);
            return current;
        }
        public Path toRealPath(LinkOption... opts) throws IOException {
            getFileSystem().provider().checkAccess(this);
            return toAbsolutePath().normalize();
        }
    }
    public Path getUserHomeDir(SessionContext session) {
        return new Folder(this).getPath("/");
    }
    public FileSystem createFileSystem(SessionContext session) {
        return new Folder(this);
    }
    public String getScheme() {
        return "saf";
    }
    public FileSystem newFileSystem(URI uri, Map<String, ?> env) {
        throw new UnsupportedOperationException();
    }
    public FileSystem getFileSystem(URI uri) {
        throw new FileSystemNotFoundException();
    }
    public Path getPath(URI uri) {
        throw new UnsupportedOperationException();
    }
    public FileStore getFileStore(Path path) {
        throw new UnsupportedOperationException();
    }
    public <V extends FileAttributeView> V getFileAttributeView(
        Path p, Class<V> type, LinkOption... opts) {
        return null;
    }
    public void copy(Path a, Path b, CopyOption... opts) {
        throw new UnsupportedOperationException();
    }

    private String path(Path p) throws IOException {
        if (!(p instanceof Node) || p.getFileSystem().provider() != this)
            throw new ProviderMismatchException();
        String value = p.toAbsolutePath().normalize().toString();
        if (!value.startsWith("/") || value.contains("/../") || value.endsWith("/.."))
            throw new AccessDeniedException(value);
        return value;
    }
    public boolean isHidden(Path p) {
        return p.getFileName() != null && p.getFileName().toString().startsWith(".");
    }
    public boolean isSameFile(Path p, Path q) throws IOException {
        return path(p).equals(path(q));
    }
    public void checkAccess(Path p, AccessMode... modes) throws IOException {
        stat(p);
        for (AccessMode m : modes)
            if (m == AccessMode.EXECUTE && !Files.isDirectory(p))
                throw new AccessDeniedException(path(p));
    }
    public void createDirectory(Path p, FileAttribute<?>... attrs) throws IOException {
        tree.mkdir(path(p));
    }
    public void delete(Path p) throws IOException {
        tree.remove(path(p));
    }
    public void move(Path p, Path q, CopyOption... opts) throws IOException {
        boolean replace = Arrays.asList(opts).contains(StandardCopyOption.REPLACE_EXISTING);
        tree.rename(path(p), path(q), replace);
    }
    public void setAttribute(Path p, String attr, Object value, LinkOption... opts) {
        throw new UnsupportedOperationException();
    }
    public DirectoryStream<Path> newDirectoryStream(Path p, DirectoryStream.Filter<? super Path> filter)
        throws IOException {
        Map<String, Attr> entries = tree.list(path(p));
        List<Path> files = new ArrayList<>(entries.size());
        Map<Long, String> dates = new HashMap<>();
        for (Map.Entry<String, Attr> entry : entries.entrySet()) {
            String name = entry.getKey();
            Node file = ((Node) p).resolve(name);
            Attr attr = entry.getValue();
            // The SFTP v3 long name only shows minute precision. Reuse its
            // formatted date for files written together, not across requests.
            String date = dates.computeIfAbsent(
                attr.time.to(TimeUnit.MINUTES), ignored -> UnixDateFormat.getUnixDate(attr.time));
            file.setAttributes(attr.forListing(name, date));
            if (filter.accept(file))
                files.add(file);
        }
        return new DirectoryStream<Path>() {
            public Iterator<Path> iterator() {
                return files.iterator();
            }
            public void close() {}
        };
    }
    static final class Attr implements BasicFileAttributes {
        final boolean dir;
        final long size;
        final FileTime time;
        Attr(boolean directory, long bytes, long modified) {
            dir = directory;
            size = bytes;
            time = FileTime.fromMillis(modified);
        }
        SftpClient.Attributes forListing(String name, String date) {
            SftpClient.Attributes result = new SftpClient.Attributes();
            result.setType(dir ? SftpConstants.SSH_FILEXFER_TYPE_DIRECTORY
                               : SftpConstants.SSH_FILEXFER_TYPE_REGULAR);
            result.setLongName((dir ? "drwxr-xr-x" : "-rw-r--r--") + " 1 phone phone " + size + " "
                + date + " " + name);
            int mode = dir ? SftpConstants.S_IFDIR | 0755 : SftpConstants.S_IFREG | 0644;
            return result.perms(mode).size(size).accessTime(time).modifyTime(time);
        }

        public boolean isRegularFile() {
            return !dir;
        }
        public boolean isDirectory() {
            return dir;
        }
        public boolean isSymbolicLink() {
            return false;
        }
        public boolean isOther() {
            return false;
        }
        public long size() {
            return size;
        }
        public FileTime lastModifiedTime() {
            return time;
        }
        public FileTime lastAccessTime() {
            return time;
        }
        public FileTime creationTime() {
            return time;
        }
        public Object fileKey() {
            return null;
        }
    }
    private Attr stat(Path p) throws IOException {
        String value = path(p);
        return ((Node) p).metadata(tree, value);
    }
    public <A extends BasicFileAttributes> A readAttributes(Path p, Class<A> type, LinkOption... opts)
        throws IOException {
        if (type != BasicFileAttributes.class)
            throw new UnsupportedOperationException();
        return type.cast(stat(p));
    }
    public Map<String, Object> readAttributes(Path p, String view, LinkOption... opts)
        throws IOException {
        Attr a = stat(p);
        Map<String, Object> result = new HashMap<>();
        result.put("isDirectory", a.dir);
        result.put("isRegularFile", !a.dir);
        result.put("isSymbolicLink", false);
        result.put("isOther", false);
        result.put("size", a.size);
        result.put("lastModifiedTime", a.time);
        result.put("lastAccessTime", a.time);
        result.put("creationTime", a.time);
        result.put("permissions", PosixFilePermissions.fromString(a.dir ? "rwxr-xr-x" : "rw-r--r--"));
        return result;
    }
    public SeekableByteChannel newByteChannel(
        Path p, Set<? extends OpenOption> options, FileAttribute<?>... attrs) throws IOException {
        return tree.open(path(p), options);
    }
}
