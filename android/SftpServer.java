package dev.yunus.pocket;

import android.content.*;
import android.util.Base64;
import java.io.*;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.*;
import java.nio.file.attribute.FileAttribute;
import java.security.*;
import java.time.Duration;
import java.util.*;
import org.apache.sshd.common.config.keys.KeyUtils;
import org.apache.sshd.common.random.JceRandomFactory;
import org.apache.sshd.common.util.OsUtils;
import org.apache.sshd.common.util.buffer.Buffer;
import org.apache.sshd.common.util.io.PathUtils;
import org.apache.sshd.common.util.security.SecurityProviderChoice;
import org.apache.sshd.common.util.security.SecurityUtils;
import org.apache.sshd.common.util.security.bouncycastle.BouncyCastleSecurityProviderRegistrar;
import org.apache.sshd.core.CoreModuleProperties;
import org.apache.sshd.server.SshServer;
import org.apache.sshd.server.auth.password.UserAuthPasswordFactory;
import org.apache.sshd.server.channel.ChannelSession;
import org.apache.sshd.server.forward.RejectAllForwardingFilter;
import org.apache.sshd.sftp.SftpModuleProperties;
import org.apache.sshd.sftp.server.*;
import org.bouncycastle.jce.provider.BouncyCastleProvider;

final class SftpServer implements Closeable {
    private final SshServer server;
    final String fingerprint;
    final String password;
    private static KeyPair hostKey(Context context) throws Exception {
        SharedPreferences p = context.getSharedPreferences("host", 0);
        String seed = p.getString("seed", null);
        if (seed == null) {
            byte[] raw = new byte[32];
            new SecureRandom().nextBytes(raw);
            seed = Base64.encodeToString(raw, Base64.NO_WRAP);
            if (!p.edit().putString("seed", seed).commit())
                throw new IOException();
        }
        PrivateKey key =
            SecurityUtils.generateEDDSAPrivateKey("ssh-ed25519", Base64.decode(seed, Base64.DEFAULT));
        return new KeyPair(SecurityUtils.recoverEDDSAPublicKey(key), key);
    }

    // Android ships a different provider with the same name. Do not
    // change the process-wide list of cryptographic providers.
    private static final class EdProvider extends BouncyCastleSecurityProviderRegistrar {
        private final Provider provider = new BouncyCastleProvider();
        @Override
        public boolean isNamedProviderUsed() {
            return false;
        }
        @Override
        public Provider getSecurityProvider() {
            return provider;
        }
        @Override
        public boolean isSecurityEntitySupported(Class<?> type, String name) {
            return "EdDSA".equalsIgnoreCase(name) || "Ed25519".equalsIgnoreCase(name);
        }
    }

    SftpServer(Context context, String ip, Pairing pairing, Tree tree) throws Exception {
        OsUtils.setAndroid(true);
        PathUtils.setUserHomeFolderResolver(() -> context.getFilesDir().toPath());
        OsUtils.setCurrentUser("phone");
        OsUtils.setCurrentWorkingDirectoryResolver(() -> context.getFilesDir().toPath());
        if (SecurityUtils.getRegisteredProvider(SecurityUtils.BOUNCY_CASTLE) == null)
            SecurityUtils.registerSecurityProvider(new EdProvider());
        KeyPair key = hostKey(context);
        // Do not route EC AlgorithmParameters through Android's limited BC provider.
        SecurityUtils.setDefaultProviderChoice(SecurityProviderChoice.EMPTY);
        SecureRandom random = new SecureRandom();
        String alphabet = "abcdefghijkmnpqrstuvwxyz23456789";
        StringBuilder code = new StringBuilder();
        for (int i = 0; i < 12; i++) code.append(alphabet.charAt(random.nextInt(alphabet.length())));
        password = code.toString();
        SshServer s = SshServer.setUpDefaultServer();
        s.setRandomFactory(JceRandomFactory.INSTANCE);
        s.setForwardingFilter(RejectAllForwardingFilter.INSTANCE);
        s.setHost(ip);
        CoreModuleProperties.MAX_CONCURRENT_SESSIONS.set(s, 24);
        CoreModuleProperties.MAX_AUTH_REQUESTS.set(s, 6);
        CoreModuleProperties.AUTH_TIMEOUT.set(s, Duration.ofSeconds(60));
        // Fit ordinary directory listings in one SFTP response over Wi-Fi.
        SftpModuleProperties.MAX_READDIR_DATA_SIZE.set(s, 48 * 1024);
        SftpModuleProperties.MAX_OPEN_HANDLES_PER_SESSION.set(s, 64);
        s.setPort(8022);
        s.setKeyPairProvider(session -> Collections.singletonList(key));
        s.setUserAuthFactories(
            Arrays.asList(new VerifiedKeys(pairing), UserAuthPasswordFactory.INSTANCE));
        s.setPublickeyAuthenticator(
            (user, pub,
                session) -> "phone".equals(user) && "ssh-ed25519".equals(KeyUtils.getKeyType(pub)));
        s.setPasswordAuthenticator((user, pass, session)
                                       -> "phone".equals(user)
                && MessageDigest.isEqual(password.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                    pass.getBytes(java.nio.charset.StandardCharsets.UTF_8)));

        s.setFileSystemFactory(new SafProvider(tree));
        s.setSubsystemFactories(Collections.singletonList(sftpSubsystem()));
        fingerprint = KeyUtils.getFingerPrint(key.getPublic());
        server = s;
    }

    private static SftpSubsystemFactory sftpSubsystem() {
        SftpSubsystemFactory factory = new SftpSubsystemFactory() {
            @Override
            public SftpSubsystem createSubsystem(ChannelSession channel) {
                return new SftpSubsystem(channel, this) {
                    // Yazi 26.9 decodes extension values as UTF-8; MINA's
                    // binary supported/supported2 records stall its handshake.
                    @Override
                    protected void appendExtensions(Buffer buffer, String versions) {
                        buffer.putString("posix-rename@openssh.com");
                        buffer.putString("1");
                    }
                };
            }
        };
        factory.setFileSystemAccessor(new SftpFileSystemAccessor() {
                @Override public SeekableByteChannel openFile(SftpSubsystemProxy sub, FileHandle fh, Path p,
                    String handle, Set<? extends OpenOption> options, FileAttribute<?>... attrs) throws IOException {
                    if (!(p instanceof SafProvider.Node))
                        throw new AccessDeniedException("Not a document");
                    return Files.newByteChannel(p, options, attrs);
                }
        });
        return factory;
    }

    void start() throws IOException {
        server.start();
    }
    @Override
    public void close() throws IOException {
        server.stop(true);
    }
}
