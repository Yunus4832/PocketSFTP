package dev.yunus.pocket;

import java.net.InetSocketAddress;
import java.security.PublicKey;
import org.apache.sshd.common.config.keys.KeyUtils;
import org.apache.sshd.common.signature.Signature;
import org.apache.sshd.common.util.buffer.Buffer;
import org.apache.sshd.server.auth.pubkey.*;
import org.apache.sshd.server.session.ServerSession;

final class VerifiedKeys extends UserAuthPublicKeyFactory {
    private final Pairing decisions;
    VerifiedKeys(Pairing decisions) {
        this.decisions = decisions;
    }

    @Override
    public UserAuthPublicKey createUserAuth(ServerSession ignored) {
        return new UserAuthPublicKey() {
            // MINA's public-key authenticator also runs on unsigned key probes.
            // Only prompt after the signature is verified for this session.
            @Override
            protected boolean verifySignature(ServerSession session, String user, String algorithm,
                PublicKey key, Buffer packet, Signature verifier, byte[] signature) throws Exception {
                if (!super.verifySignature(session, user, algorithm, key, packet, verifier, signature))
                    return false;
                String fp = KeyUtils.getFingerPrint(key);
                if (!fp.startsWith("SHA256:"))
                    return false;
                InetSocketAddress remote =
                    (InetSocketAddress) session.getIoSession().getRemoteAddress();
                return session.isOpen() && decisions.authorize(fp, remote.getAddress().getHostAddress())
                    && session.isOpen();
            }
        };
    }
}
