package cn.nukkit.network.encryption;

import cn.nukkit.Server;
import com.google.common.primitives.Longs;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.jose4j.json.JsonUtil;
import org.jose4j.jwt.JwtClaims;
import org.jose4j.jwt.consumer.JwtContext;
import org.jose4j.lang.JoseException;

import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.security.spec.InvalidKeySpecException;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import static cn.nukkit.network.encryption.JsonUtils.childAsType;
import static cn.nukkit.network.encryption.JsonUtils.childAsTypeOrDefault;

public final class ChainValidationResult {
    private final boolean signed;
    private final Map<String, Object> parsedPayload;
    private final JwtContext jwtContext;

    private IdentityClaims identityClaims;

    public ChainValidationResult(boolean signed, String rawPayload) throws JoseException {
        this(signed, JsonUtil.parseJson(rawPayload));
    }

    public ChainValidationResult(boolean signed, Map<String, Object> parsedPayload) {
        this.signed = signed;
        this.parsedPayload = Objects.requireNonNull(parsedPayload);
        this.jwtContext = null;
    }

    public ChainValidationResult(boolean signed, JwtContext context) {
        this.signed = signed;
        this.jwtContext = Objects.requireNonNull(context);
        this.parsedPayload = null;
    }

    public boolean signed() {
        return signed;
    }

    public Map<String, Object> rawIdentityClaims() {
        if (parsedPayload == null) {
            return jwtContext.getJwtClaims().getClaimsMap();
        } else {
            return new HashMap<>(parsedPayload);
        }
    }

    public IdentityClaims identityClaims() throws IllegalStateException {
        if (identityClaims == null) {
            if (parsedPayload == null) {
                identityClaims = createClaims();
            } else {
                identityClaims = createLegacyClaims();
            }
        }
        return identityClaims;
    }

    private IdentityClaims createLegacyClaims() {
        String identityPublicKey = childAsType(parsedPayload, "identityPublicKey", String.class);
        Map<?, ?> extraData = childAsType(parsedPayload, "extraData", Map.class);

        String displayName = childAsType(extraData, "displayName", String.class);
        String identityString = childAsType(extraData, "identity", String.class);
        // XUID is only present for Xbox-authenticated clients; legacy (e.g. v1.1.0) and offline
        // clients omit it, so treat it as optional instead of failing the whole login.
        String xuid = childAsTypeOrDefault(extraData, "XUID", String.class, null);
        Object titleId = extraData.get("titleId");

        UUID identity;
        try {
            identity = UUID.fromString(identityString);
        } catch (Exception exception) {
            throw new IllegalStateException("identity node is an invalid UUID");
        }

        Long neteaseUid = null;
        String neteaseSid = null;
        String neteasePlatform = null;
        String neteaseClientOsName = null;
        String neteaseEnv = null;
        String neteaseClientEngineVersion = null;
        String neteaseClientPatchVersion = null;
        String neteaseClientBit = null;
        if (Server.getInstance().netEaseMode) {
            neteaseUid = readNetEaseUid(extraData);
            neteaseSid = childAsTypeOrDefault(extraData, "netease_sid", String.class, null);
            neteasePlatform = childAsTypeOrDefault(extraData, "platform", String.class, null);
            neteaseClientOsName = childAsTypeOrDefault(extraData, "os_name", String.class, null);
            neteaseEnv = childAsTypeOrDefault(extraData, "env", String.class, null);
            neteaseClientEngineVersion = childAsTypeOrDefault(extraData, "engineVersion", String.class, null);
            neteaseClientPatchVersion = childAsTypeOrDefault(extraData, "patchVersion", String.class, null);
            neteaseClientBit = childAsTypeOrDefault(extraData, "bit", String.class, null);
        }

        return new IdentityClaims(
                new IdentityData(displayName, identity, xuid, (String) titleId, null,
                        neteaseUid, neteaseSid, neteasePlatform, neteaseClientOsName, neteaseEnv,
                        neteaseClientEngineVersion, neteaseClientPatchVersion, neteaseClientBit),
                identityPublicKey
        );
    }

    private static @Nullable Long readNetEaseUid(Map<?, ?> extraData) {
        Object value = extraData.get("uid");
        if (value == null) {
            value = extraData.get("netease_uid");
        }
        if (!(value instanceof Number || value instanceof String)) {
            return null;
        }
        // 网易离线开发端用 "0" 表示未登录账号。
        Long uid = Longs.tryParse(value.toString());
        return uid != null && uid > 0 ? uid : null;
    }

    private IdentityClaims createClaims() {
        JwtClaims claims = jwtContext.getJwtClaims();

        String identityPublicKey = claims.getClaimValueAsString("cpk");
        String displayName = claims.getClaimValueAsString("xname");
        String xuid = claims.getClaimValueAsString("xid");
        String minecraftId = claims.getClaimValueAsString("mid");
        UUID identity = EncryptionUtils.deriveIdentity(xuid, minecraftId, displayName);

        return new IdentityClaims(
                new IdentityData(displayName, identity, xuid, null, minecraftId,
                        null, null, null, null,
                        null,null, null, null),
                identityPublicKey
        );
    }

    public static final class IdentityClaims {
        public final IdentityData extraData;
        public final String identityPublicKey;
        private PublicKey parsedIdentityPublicKey;

        private IdentityClaims(IdentityData extraData, String identityPublicKey) {
            this.extraData = extraData;
            this.identityPublicKey = identityPublicKey;
        }

        public PublicKey parsedIdentityPublicKey() throws NoSuchAlgorithmException, InvalidKeySpecException {
            if (parsedIdentityPublicKey == null) {
                parsedIdentityPublicKey = EncryptionUtils.parseKey(identityPublicKey);
            }
            return parsedIdentityPublicKey;
        }
    }

    public static final class IdentityData {
        public final String displayName;
        /**
         * Identity UUID, derived from the XUID when online, or from the username when offline.
         * @deprecated v818: Use {@link #minecraftId} instead.
         */
        @SuppressWarnings("dep-ann")
        @Nullable
        public final UUID identity;
        public final String xuid;
        public final @Nullable String titleId;
        /**
         * The player's Minecraft PlayFab ID
         * @since v818
         */
        @Nullable
        public final String minecraftId;

        @Nullable
        public Long neteaseUid;
        @Nullable
        public String neteaseSid;
        @Nullable
        public String neteasePlatform;
        @Nullable
        public String neteaseClientOsName;
        @Nullable
        public String neteaseEnv;
        @Nullable
        public String neteaseClientEngineVersion;
        @Nullable
        public String neteaseClientPatchVersion;
        @Nullable
        public String neteaseClientBit;

        private IdentityData(String displayName, @Nullable UUID identity, String xuid, @Nullable String titleId, @Nullable String minecraftId,
                             @Nullable Long neteaseUid, @Nullable String neteaseSid, @Nullable String neteasePlatform, @Nullable String neteaseClientOsName,
                             @Nullable String neteaseEnv, @Nullable String neteaseClientEngineVersion, @Nullable String neteaseClientPatchVersion, @Nullable String neteaseClientBit) {
            this.displayName = displayName;
            this.identity = identity;
            this.xuid = xuid;
            this.titleId = titleId;
            this.minecraftId = minecraftId;

            this.neteaseUid = neteaseUid;
            this.neteaseSid = neteaseSid;
            this.neteasePlatform = neteasePlatform;
            this.neteaseClientOsName = neteaseClientOsName;
            this.neteaseEnv = neteaseEnv;
            this.neteaseClientEngineVersion = neteaseClientEngineVersion;
            this.neteaseClientPatchVersion = neteaseClientPatchVersion;
            this.neteaseClientBit = neteaseClientBit;
        }
    }
}
