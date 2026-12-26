package cn.nukkit.network.encryption;

import cn.nukkit.Nukkit;
import cn.nukkit.Server;
import cn.nukkit.network.protocol.types.auth.AuthPayload;
import cn.nukkit.network.protocol.types.auth.AuthType;
import cn.nukkit.network.protocol.types.auth.CertificateChainPayload;
import cn.nukkit.network.protocol.types.auth.TokenPayload;
import lombok.experimental.UtilityClass;
import lombok.extern.log4j.Log4j2;
import org.jose4j.json.JsonUtil;
import org.jose4j.json.internal.json_simple.parser.JSONParser;
import org.jose4j.json.internal.json_simple.parser.ParseException;
import org.jose4j.jwa.AlgorithmConstraints;
import org.jose4j.jwk.HttpsJwks;
import org.jose4j.jws.AlgorithmIdentifiers;
import org.jose4j.jws.JsonWebSignature;
import org.jose4j.jwt.JwtClaims;
import org.jose4j.jwt.consumer.InvalidJwtException;
import org.jose4j.jwt.consumer.JwtConsumer;
import org.jose4j.jwt.consumer.JwtConsumerBuilder;
import org.jose4j.jwt.consumer.JwtContext;
import org.jose4j.jwx.HeaderParameterNames;
import org.jose4j.keys.resolvers.HttpsJwksVerificationKeyResolver;
import org.jose4j.lang.JoseException;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.NoSuchPaddingException;
import javax.crypto.SecretKey;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.HttpsURLConnection;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.X509EncodedKeySpec;
import java.util.*;

/**
 * <a href="https://github.com/CloudburstMC/Protocol/blob/6b48673067d5c0e60f5e0a5a7e889dbf2aafa1a1/bedrock/bedrock-common/src/main/java/com/nukkitx/protocol/bedrock/util/EncryptionUtils.java">...</a>
 */
@Log4j2
@UtilityClass
public class EncryptionUtils {
    public static final ECPublicKey MOJANG_PUBLIC_KEY;
    @Deprecated
    public static final ECPublicKey OLD_MOJANG_PUBLIC_KEY;
    public static final ECPublicKey NETEASE_PUBLIC_KEY;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final String MOJANG_PUBLIC_KEY_BASE64 =
            "MHYwEAYHKoZIzj0CAQYFK4EEACIDYgAECRXueJeTDqNRRgJi/vlRufByu/2G0i2Ebt6YMar5QX/R0DIIyrJMcUpruK4QveTfJSTp3Shlq4Gk34cD/4GUWwkv0DVuzeuB+tXija7HBxii03NHDbPAD0AKnLr2wdAp";
    private static final String OLD_MOJANG_PUBLIC_KEY_BASE64 =
            "MHYwEAYHKoZIzj0CAQYFK4EEACIDYgAE8ELkixyLcwlZryUQcu1TvPOmI2B7vX83ndnWRUaXm74wFfa5f/lwQNTfrLVHa2PmenpGI6JhIMUJaWZrjmMj90NoKNFSNBuKdm8rYiXsfaz3K36x/1U26HpG0ZxK/V1V";
    private static final String NETEASE_PUBLIC_KEY_BASE64 =
            "MHYwEAYHKoZIzj0CAQYFK4EEACIDYgAEEsmU+IF/XeAF3yiqJ7Ko36btx6JtdB26wV9Eyw4AYR/nmesznkfXxwQ4B0NkSnGIZccbb2f3nFUYughKSoAcNHx+lQm8F9h9RwhrNgeN907z06LUA2AqWcwqasxyaU0E";
    private static final KeyPairGenerator KEY_PAIR_GEN;
    private static final byte[] P384_SPKI_PREFIX_24;
    private static final java.math.BigInteger P384_ORDER;
    private static final int MAX_RETAINED_JWS_SCRATCH_BYTES = 512 * 1024;
    private static final int MAX_NATIVE_JWS_INPUT_BYTES = 8 * 1024 * 1024;

    private static final class NativeP384Scratch {
        byte[] msgBuf = new byte[8192];
        final byte[] sigB64_128 = new byte[128];
        final byte[] sig96 = new byte[96];
        final byte[] priv48 = new byte[48];
        final byte[] key32 = new byte[32];
        boolean inUse;

        byte[] ensureMsgCapacity(int needed) {
            if (this.msgBuf.length >= needed) {
                return this.msgBuf;
            }
            if (needed <= MAX_RETAINED_JWS_SCRATCH_BYTES) {
                this.msgBuf = new byte[Math.min(MAX_RETAINED_JWS_SCRATCH_BYTES,
                        Math.max(needed, this.msgBuf.length << 1))];
                return this.msgBuf;
            }
            return new byte[needed];
        }
    }

    private static final ThreadLocal<NativeP384Scratch> NATIVE_P384_SCRATCH =
            ThreadLocal.withInitial(NativeP384Scratch::new);

    public static final String ALGORITHM_TYPE = AlgorithmIdentifiers.ECDSA_USING_P384_CURVE_AND_SHA384;
    private static final org.jose4j.jwa.AlgorithmConstraints ALGORITHM_CONSTRAINTS =
            new AlgorithmConstraints(AlgorithmConstraints.ConstraintType.PERMIT, ALGORITHM_TYPE);

    private static final String DISCOVERY_ENDPOINT =
            "https://client.discovery.minecraft-services.net/api/v1.0/discovery/MinecraftPE/builds/1.0.0.0";

    public static final JwtConsumer OFFLINE_CONSUMER = new JwtConsumerBuilder()
            .setSkipAllValidators()
            .setSkipSignatureVerification()
            .setRequireExpirationTime()
            .setSkipDefaultAudienceValidation()
            .build();

    /**
     * Lazy holder for JWT consumers to avoid blocking network calls during class initialization.
     * These are only needed for v1.21.90+ authentication.
     */
    private static class JwtConsumerHolder {
        private static volatile Map<String, Object> DISCOVERY_DATA = null;
        private static volatile Map<String, Object> OPENID_CONFIGURATION = null;
        private static volatile JwtConsumer MOJANG_CONSUMER = null;
        private static final Object LOCK = new Object();
        private static volatile AuthCacheManager CACHE_MANAGER = null;

        private static final JwtConsumer OFFLINE_CONSUMER = EncryptionUtils.OFFLINE_CONSUMER;

        private static AuthCacheManager getCacheManager() {
            if (CACHE_MANAGER != null) {
                return CACHE_MANAGER;
            }

            synchronized (LOCK) {
                if (CACHE_MANAGER != null) {
                    return CACHE_MANAGER;
                }

                // Initialize cache manager with data path from Nukkit
                String dataPath = Nukkit.DATA_PATH;
                CACHE_MANAGER = new AuthCacheManager(dataPath);
                return CACHE_MANAGER;
            }
        }

        private static Map<String, Object> getDiscoveryData() {
            if (DISCOVERY_DATA != null) {
                return DISCOVERY_DATA;
            }

            synchronized (LOCK) {
                if (DISCOVERY_DATA != null) {
                    return DISCOVERY_DATA;
                }

                // Try to load from disk cache first
                AuthCacheManager cacheManager = getCacheManager();
                Map<String, Object> cachedData = cacheManager.loadDiscoveryData();
                if (cachedData != null) {
                    DISCOVERY_DATA = cachedData;
                    log.debug("Using cached discovery data from disk");
                    return cachedData;
                }

                // Cache miss or expired, fetch from remote
                log.debug("Discovery cache miss, fetching from remote: {}", DISCOVERY_ENDPOINT);

                int maxRetries = 3;
                long retryDelay = 1000; // 1 second

                for (int attempt = 1; attempt <= maxRetries; attempt++) {
                    try {
                        URL url = new URL(DISCOVERY_ENDPOINT);
                        HttpsURLConnection connection = (HttpsURLConnection) url.openConnection();
                        connection.setRequestMethod("GET");
                        connection.setRequestProperty("Accept", "application/json");
                        connection.setConnectTimeout(5000);
                        connection.setReadTimeout(5000);
                        connection.connect();
                        if (connection.getResponseCode() != 200) {
                            throw new IOException("Failed to fetch discovery data: " + connection.getResponseMessage());
                        }
                        try(InputStream stream = connection.getInputStream();
                            InputStreamReader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                            //noinspection unchecked
                            JSONParser parser = new JSONParser();
                            Map<String, Object> data = (Map<String, Object>) parser.parse(reader);
                            DISCOVERY_DATA = data;
                            // Save to disk cache
                            cacheManager.saveDiscoveryData(data);
                            return data;
                        }
                    } catch (ParseException | IOException e) {
                        if (attempt < maxRetries) {
                            log.error("Failed to fetch discovery data (attempt {}/{}): {}. Retrying in {}ms...", attempt, maxRetries, e.getMessage(), retryDelay);
                            try {
                                Thread.sleep(retryDelay);
                                retryDelay *= 2;
                            } catch (InterruptedException ie) {
                                Thread.currentThread().interrupt();
                                throw new AssertionError("Interrupted while retrying discovery data fetch", ie);
                            }
                        } else {
                            throw new AssertionError("Unable to fetch discovery data from " + DISCOVERY_ENDPOINT + " after " + maxRetries + " attempts", e);
                        }
                    }
                }
                throw new AssertionError("Failed to fetch discovery data after all retries");
            }
        }

        @SuppressWarnings("unchecked")
        private static Map<String, Object> getAuthEnvironment() {
            Map<String, Object> discoveryData = getDiscoveryData();
            Map<String, Object> result = (Map<String, Object>) discoveryData.get("result");

            if (result == null) {
                throw new AssertionError("Discovery data does not contain 'result' key" + discoveryData);
            }
            Map<String, Object> environments = (Map<String, Object>) result.get("serviceEnvironments");
            if (environments == null) {
                throw new AssertionError("Discovery data does not contain 'serviceEnvironments' key" + result);
            }
            Map<String, Object> authEnv = (Map<String, Object>) environments.get("auth");
            if (authEnv == null) {
                throw new AssertionError("Discovery data does not contain 'auth' environment" + environments);
            }
            Map<String, Object> prodEnv = (Map<String, Object>) authEnv.get("prod");
            if (prodEnv == null) {
                throw new AssertionError("Discovery data does not contain 'prod' environment" + authEnv);
            }
            return prodEnv;
        }

        private static String getServiceUri() {
            String issuer = (String) getAuthEnvironment().get("serviceUri");
            if (issuer == null) {
                throw new AssertionError("Discovery data does not contain 'issuer' key in 'prod' environment");
            }
            return issuer;
        }

        private static Map<String, Object> getOpenIdConfiguration() {
            if (OPENID_CONFIGURATION != null) {
                return OPENID_CONFIGURATION;
            }

            synchronized (LOCK) {
                if (OPENID_CONFIGURATION != null) {
                    return OPENID_CONFIGURATION;
                }

                // Try to load from disk cache first
                AuthCacheManager cacheManager = getCacheManager();
                Map<String, Object> cachedConfig = cacheManager.loadOpenIdConfiguration();
                if (cachedConfig != null) {
                    OPENID_CONFIGURATION = cachedConfig;
                    log.debug("Using cached OpenID configuration from disk");
                    return cachedConfig;
                }

                // Cache miss or expired, fetch from remote
                String serviceUri = getServiceUri();
                String openIdConfigUrl = serviceUri + "/.well-known/openid-configuration";
                log.debug("OpenID configuration cache miss, fetching from remote: {}", openIdConfigUrl);

                int maxRetries = 3;
                long retryDelay = 1000; // 1 second

                for (int attempt = 1; attempt <= maxRetries; attempt++) {
                    try {
                        URL url = new URL(openIdConfigUrl);
                        HttpsURLConnection connection = (HttpsURLConnection) url.openConnection();
                        connection.setRequestMethod("GET");
                        connection.setRequestProperty("Accept", "application/json");
                        connection.setConnectTimeout(5000);
                        connection.setReadTimeout(5000);
                        connection.connect();
                        if (connection.getResponseCode() != 200) {
                            throw new IOException("Failed to fetch OpenID configuration: " + connection.getResponseMessage());
                        }
                        try (InputStream stream = connection.getInputStream();
                             InputStreamReader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                            //noinspection unchecked
                            JSONParser parser = new JSONParser();
                            Map<String, Object> config = (Map<String, Object>) parser.parse(reader);
                            OPENID_CONFIGURATION = config;
                            // Save to disk cache
                            cacheManager.saveOpenIdConfiguration(config);
                            return config;
                        }
                    } catch (ParseException | IOException e) {
                        if (attempt < maxRetries) {
                            log.error("Failed to fetch OpenID configuration (attempt {}/{}): {}. Retrying in {}ms...", attempt, maxRetries, e.getMessage(), retryDelay);
                            try {
                                Thread.sleep(retryDelay);
                                retryDelay *= 2;
                            } catch (InterruptedException ie) {
                                Thread.currentThread().interrupt();
                                throw new AssertionError("Interrupted while retrying OpenID configuration fetch", ie);
                            }
                        } else {
                            throw new AssertionError("Unable to fetch OpenID configuration from " + openIdConfigUrl + " after " + maxRetries + " attempts", e);
                        }
                    }
                }
                throw new AssertionError("Failed to fetch OpenID configuration after all retries");
            }
        }

        private static String getJwksUrl() {
            Map<String, Object> openIdConfiguration = getOpenIdConfiguration();
            String jwksUrl = (String) openIdConfiguration.get("jwks_uri");
            if (jwksUrl == null || jwksUrl.isEmpty()) {
                throw new AssertionError("OpenID configuration does not contain 'jwks_uri' key: " + openIdConfiguration);
            }
            return jwksUrl;
        }

        private static String getIssuer() {
            Map<String, Object> openIdConfiguration = getOpenIdConfiguration();
            String issuer = (String) openIdConfiguration.get("issuer");
            if (issuer == null || issuer.isEmpty()) {
                throw new AssertionError("OpenID configuration does not contain 'issuer' key: " + openIdConfiguration);
            }
            return issuer;
        }

        private static JwtConsumer getMojangConsumer() {
            if (MOJANG_CONSUMER != null) {
                return MOJANG_CONSUMER;
            }

            synchronized (LOCK) {
                if (MOJANG_CONSUMER != null) {
                    return MOJANG_CONSUMER;
                }

                String jwksUrl = getJwksUrl();
                String issuer = getIssuer();

                HttpsJwks jwks = new HttpsJwks(jwksUrl);
                HttpsJwksVerificationKeyResolver resolver = new HttpsJwksVerificationKeyResolver(jwks);

                JwtConsumer consumer = new JwtConsumerBuilder()
                        .setVerificationKeyResolver(resolver)
                        .setRequireExpirationTime()
                        .setRequireSubject()
                        .setExpectedAudience(true, "api://auth-minecraft-services/multiplayer")
                        .setExpectedIssuer(issuer)
                        .build();

                MOJANG_CONSUMER = consumer;
                return consumer;
            }
        }
    }

    static {
        // DO NOT REMOVE THIS
        // Since Java 8u231, secp384r1 is deprecated and will throw an exception.
        String namedGroups = System.getProperty("jdk.tls.namedGroups");
        System.setProperty("jdk.tls.namedGroups", namedGroups == null || namedGroups.isEmpty() ? "secp384r1" : namedGroups + ", secp384r1");

        try {
            KEY_PAIR_GEN = KeyPairGenerator.getInstance("EC");
            KEY_PAIR_GEN.initialize(new ECGenParameterSpec("secp384r1"));
            MOJANG_PUBLIC_KEY = parseKey(MOJANG_PUBLIC_KEY_BASE64);
            OLD_MOJANG_PUBLIC_KEY = parseKey(OLD_MOJANG_PUBLIC_KEY_BASE64);
            NETEASE_PUBLIC_KEY = parseKey(NETEASE_PUBLIC_KEY_BASE64);
            P384_SPKI_PREFIX_24 = Arrays.copyOf(MOJANG_PUBLIC_KEY.getEncoded(), 24);
            P384_ORDER = MOJANG_PUBLIC_KEY.getParams().getOrder();
        } catch (NoSuchAlgorithmException | InvalidAlgorithmParameterException | InvalidKeySpecException e) {
            throw new AssertionError("Unable to initialize required encryption", e);
        }
    }

    /**
     * Generate EC public key from base 64 encoded string
     *
     * @param b64 base 64 encoded key
     * @return key generated
     * @throws NoSuchAlgorithmException runtime does not support the EC key spec
     * @throws InvalidKeySpecException  input does not conform with EC key spec
     */
    public static ECPublicKey parseKey(String b64) throws NoSuchAlgorithmException, InvalidKeySpecException {
        return (ECPublicKey) KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(b64)));
    }

    /**
     * Create EC key pair to be used for handshake and encryption
     *
     * @return EC KeyPair
     */
    public static KeyPair createKeyPair() {
        return KEY_PAIR_GEN.generateKeyPair();
    }

    /**
     * Derive the identity UUID from the claims of a v1.21.90+ login token.
     * <p>
     * Split screen guests carry no XUID, so deriving from it alone would collapse every such
     * player onto a single UUID and make them evict each other as duplicate logins.
     *
     * @param xuid        Xbox user id, absent for guests and unauthenticated clients
     * @param minecraftId PlayFab id
     * @param displayName player name reported by the client
     * @return identity UUID
     * @throws IllegalStateException if none of the claims identify the client
     */
    public static UUID deriveIdentity(String xuid, String minecraftId, String displayName) {
        if (xuid != null && !xuid.isBlank()) {
            return UUID.nameUUIDFromBytes(("pocket-auth-1-xuid:" + xuid).getBytes(StandardCharsets.UTF_8));
        }
        if (minecraftId != null && !minecraftId.isBlank()) {
            return UUID.nameUUIDFromBytes(("pocket-auth-1-mid:" + minecraftId).getBytes(StandardCharsets.UTF_8));
        }
        return deriveOfflineIdentity(displayName);
    }

    /**
     * Derive the identity UUID of a player who is not authenticated with Xbox Live.
     * <p>
     * Offline clients supply no trustworthy identifier: the legacy certificate chain carries a
     * client generated UUID while the v1.21.90+ token carries none at all. Deriving from the
     * display name is the only value both login formats can agree on, and keeps the identity
     * stable when a player updates their client or reinstalls the game.
     * <p>
     * 名字大小写不区分玩家：按小写派生，与查找表键及按名存档路径的大小写约定一致，
     * 否则同一名字的大小写变体会互踢并来回迁移数据。
     * The name identifies the player case-insensitively: derive from the lowercase form to match
     * the lookup table keys and name-keyed data paths, or case variants of one name would evict
     * each other and ping-pong their data between identities.
     *
     * @param displayName player name reported by the client
     * @return identity UUID
     * @throws IllegalStateException if the client reported no usable name
     */
    public static UUID deriveOfflineIdentity(String displayName) {
        if (displayName == null || displayName.isBlank()) {
            throw new IllegalStateException("Unable to derive an identity: the login carries no XUID, no PlayFab id and no name");
        }
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + displayName.toLowerCase(Locale.ROOT)).getBytes(StandardCharsets.UTF_8));
    }

    public static byte[] verifyClientData(String clientDataJwt, String identityPublicKey)
            throws NoSuchAlgorithmException, InvalidKeySpecException, JoseException {
        return verifyClientData(clientDataJwt, parseKey(identityPublicKey));
    }

    private static byte[] extractP384Spki120(PublicKey key) {
        if (!(key instanceof ECPublicKey)) {
            return null;
        }
        byte[] encoded = key.getEncoded();
        if (encoded == null || encoded.length != 120
                || Arrays.mismatch(encoded, 0, 24, P384_SPKI_PREFIX_24, 0, 24) != -1) {
            return null;
        }
        return encoded;
    }

    private static boolean extractP384PrivateScalar48(PrivateKey key, byte[] out48) {
        if (!(key instanceof java.security.interfaces.ECPrivateKey ecPriv)) {
            return false;
        }
        java.security.spec.ECParameterSpec params = ecPriv.getParams();
        if (params == null || params.getCurve() == null
                || params.getCurve().getField().getFieldSize() != 384
                || !P384_ORDER.equals(params.getOrder())) {
            return false;
        }
        java.math.BigInteger s = ecPriv.getS();
        if (s == null || s.signum() <= 0 || s.compareTo(P384_ORDER) >= 0) {
            return false;
        }
        byte[] raw = s.toByteArray();
        Arrays.fill(out48, (byte) 0);
        try {
            if (raw.length == 49 && raw[0] == 0) {
                System.arraycopy(raw, 1, out48, 0, 48);
                return true;
            }
            if (raw.length <= 48) {
                System.arraycopy(raw, 0, out48, 48 - raw.length, raw.length);
                return true;
            }
            return false;
        } finally {
            Arrays.fill(raw, (byte) 0);
        }
    }

    private static boolean copyAsciiRange(String s, int start, int len, byte[] dst) {
        for (int i = 0; i < len; i++) {
            char c = s.charAt(start + i);
            if (c > 0x7F) {
                return false;
            }
            dst[i] = (byte) c;
        }
        return true;
    }

    private static int trimmedBase64UrlLen(String jws, int start, int end) {
        int len = end - start;
        if (len < 0) {
            return -1;
        }
        while (len > 0 && jws.charAt(start + len - 1) == '=') {
            len--;
        }
        return (len & 3) == 1 ? -1 : len;
    }

    private static byte[] decodeBase64UrlBytesOrNull(byte[] asciiBuf, int start, int len) {
        if (len < 0 || (len & 3) == 1) {
            return null;
        }
        if (len == 0) {
            return new byte[0];
        }
        try {
            java.nio.ByteBuffer out = Base64.getUrlDecoder().decode(java.nio.ByteBuffer.wrap(asciiBuf, start, len));
            if (out.hasArray() && out.arrayOffset() == 0 && out.position() == 0 && out.remaining() == out.array().length) {
                return out.array();
            }
            byte[] arr = new byte[out.remaining()];
            out.get(arr);
            return arr;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static byte[] decodeBase64UrlSliceOrNull(String jws, int start, int end) {
        int len = trimmedBase64UrlLen(jws, start, end);
        if (len < 0) {
            return null;
        }
        byte[] ascii = new byte[len];
        if (!copyAsciiRange(jws, start, len, ascii)) {
            return null;
        }
        return decodeBase64UrlBytesOrNull(ascii, 0, len);
    }

    private static int verifyCompactEs384InScratch(String jws, int dot2, byte[] spki120,
                                                   NativeP384Scratch sc, byte[] msgBuf,
                                                   cn.nukkit.utils.nativeaccel.NukkitNativeBackend backend) {
        int sigStart = dot2 + 1;
        int sigChars = trimmedBase64UrlLen(jws, sigStart, jws.length());
        if (sigChars != 128 || !copyAsciiRange(jws, sigStart, 128, sc.sigB64_128)) {
            return -1;
        }
        try {
            if (Base64.getUrlDecoder().decode(sc.sigB64_128, sc.sig96) != 96) {
                return -1;
            }
        } catch (IllegalArgumentException e) {
            return -1;
        }
        if (!copyAsciiRange(jws, 0, dot2, msgBuf)) {
            return -1;
        }
        return backend.cryptoEs384Verify(msgBuf, 0, dot2, sc.sig96, 0, spki120, 23);
    }

    public static byte[] verifyClientData(String clientDataJwt, PublicKey identityPublicKey) throws JoseException {
        if (clientDataJwt != null && cn.nukkit.utils.nativeaccel.NukkitNative.isCryptoEnabled()) {
            cn.nukkit.utils.nativeaccel.NukkitNativeBackend backend =
                    cn.nukkit.utils.nativeaccel.NukkitNative.backend();
            byte[] spki120 = backend != null ? extractP384Spki120(identityPublicKey) : null;
            if (spki120 != null) {
                int dot1 = clientDataJwt.indexOf('.');
                int dot2 = dot1 > 0 ? clientDataJwt.indexOf('.', dot1 + 1) : -1;
                if (dot1 > 0 && dot1 <= 1024 && dot2 > dot1 && dot2 <= MAX_NATIVE_JWS_INPUT_BYTES
                        && clientDataJwt.indexOf('.', dot2 + 1) < 0) {
                    int payloadB64Len = trimmedBase64UrlLen(clientDataJwt, dot1 + 1, dot2);
                    byte[] headerBytes = payloadB64Len >= 0 ? decodeBase64UrlSliceOrNull(clientDataJwt, 0, dot1) : null;
                    if (headerBytes != null) {
                        Map<String, Object> headerMap = null;
                        try {
                            headerMap = JsonUtil.parseJson(new String(headerBytes, StandardCharsets.UTF_8));
                        } catch (JoseException ignored) {
                            // Fall through to jose4j for exact exception message.
                        }
                        if (headerMap != null
                                && ALGORITHM_TYPE.equals(headerMap.get(HeaderParameterNames.ALGORITHM))
                                && !headerMap.containsKey(HeaderParameterNames.CRITICAL)
                                && !headerMap.containsKey("b64")) {
                            NativeP384Scratch sc = NATIVE_P384_SCRATCH.get();
                            if (!sc.inUse) {
                                sc.inUse = true;
                                try {
                                    byte[] msgBuf = sc.ensureMsgCapacity(dot2);
                                    int rc = verifyCompactEs384InScratch(clientDataJwt, dot2, spki120, sc, msgBuf, backend);
                                    if (rc == 0) {
                                        return null;
                                    }
                                    if (rc == 1) {
                                        byte[] payloadBytes = decodeBase64UrlBytesOrNull(msgBuf, dot1 + 1, payloadB64Len);
                                        if (payloadBytes != null) {
                                            return payloadBytes;
                                        }
                                    }
                                } finally {
                                    sc.inUse = false;
                                }
                            }
                        }
                    }
                }
            }
        }
        JsonWebSignature clientData = new JsonWebSignature();
        clientData.setCompactSerialization(clientDataJwt);
        clientData.setKey(identityPublicKey);
        if (!clientData.verifySignature()) {
            return null;
        }
        return clientData.getUnverifiedPayloadBytes();
    }

    public static ChainValidationResult validatePayload(AuthPayload payload)
            throws JoseException, NoSuchAlgorithmException, InvalidKeySpecException, InvalidJwtException {
        if (payload instanceof CertificateChainPayload chainPayload) {
            List<String> chain = chainPayload.getChain();
            if (chain == null || chain.isEmpty()) {
                throw new IllegalStateException("Certificate chain is empty");
            }
            return validateChain(chain);
        } else if (payload instanceof TokenPayload tokenPayload) {
            String token = tokenPayload.getToken();
            if (token == null || token.isEmpty()) {
                throw new IllegalStateException("Token is empty");
            }
            return validateToken(payload.getAuthType(), token);
        } else {
            throw new IllegalArgumentException("Unsupported AuthPayload type: " + payload.getClass().getName());
        }
    }

    public static ChainValidationResult validateChain(List<String> chain)
            throws JoseException, NoSuchAlgorithmException, InvalidKeySpecException {
        switch (chain.size()) {
            case 1:
                // offline / proxied
                JsonWebSignature identity = new JsonWebSignature();
                identity.setCompactSerialization(chain.get(0));
                return new ChainValidationResult(false, identity.getUnverifiedPayload());
            case 3:
                if (cn.nukkit.utils.nativeaccel.NukkitNative.isCryptoEnabled()) {
                    cn.nukkit.utils.nativeaccel.NukkitNativeBackend backend =
                            cn.nukkit.utils.nativeaccel.NukkitNative.backend();
                    if (backend != null) {
                        ChainValidationResult fastChain = tryValidateChain3Native(chain, backend);
                        if (fastChain != null) {
                            return fastChain;
                        }
                    }
                }
                boolean signed = true;
                ECPublicKey currentKey = null;
                Map<String, Object> parsedPayload = null;
                for (int i = 0; i < 3; i++) {
                    JsonWebSignature signature = new JsonWebSignature();
                    signature.setCompactSerialization(chain.get(i));

                    ECPublicKey expectedKey = parseKey(signature.getHeader(HeaderParameterNames.X509_URL));

                    if (currentKey == null) {
                        currentKey = expectedKey;
                    } else if (!currentKey.equals(expectedKey)) {
                        signed = false;
                        // throw new IllegalStateException("Received broken chain");
                    }

                    signature.setAlgorithmConstraints(ALGORITHM_CONSTRAINTS);
                    signature.setKey(currentKey);
                    if (!signature.verifySignature()) {
                        signed = false;
                        // throw new IllegalStateException("Chain signature doesn't match content");
                    }

                    // the second chain entry has to be signed by Mojang or NetEase
                    if (i == 1 && !currentKey.equals(MOJANG_PUBLIC_KEY) && (!Server.getInstance().netEaseMode || !currentKey.equals(NETEASE_PUBLIC_KEY))) {
                        signed = false;
                        // throw new IllegalStateException("The chain isn't signed by Mojang!");
                    }

                    parsedPayload = JsonUtil.parseJson(signature.getUnverifiedPayload());
                    String identityPublicKey = JsonUtils.childAsType(parsedPayload, "identityPublicKey", String.class);
                    currentKey = parseKey(identityPublicKey);
                }
                return new ChainValidationResult(signed, parsedPayload);
            default:
                throw new IllegalStateException("Unexpected login chain length");
        }
    }

    public static ChainValidationResult validateToken(AuthType type, String token) throws InvalidJwtException, JoseException {
        JwtContext context;
        if (type != AuthType.FULL && type != AuthType.GUEST) {
            if (type == AuthType.SELF_SIGNED) {
                context = OFFLINE_CONSUMER.process(token);
                return new ChainValidationResult(false, context);
            } else {
                throw new JoseException("Unsupported AuthType: " + type);
            }
        } else {
            context = JwtConsumerHolder.getMojangConsumer().process(token);
            return new ChainValidationResult(true, context);
        }
    }

    /**
     * Generate the secret key used to encrypt the connection
     *
     * @param localPrivateKey local private key
     * @param remotePublicKey remote public key
     * @param token           token generated or received from the server
     * @return secret key used to encrypt connection
     * @throws InvalidKeyException keys provided are not EC spec
     */
    private static ChainValidationResult tryValidateChain3Native(
            List<String> chain,
            cn.nukkit.utils.nativeaccel.NukkitNativeBackend backend)
            throws NoSuchAlgorithmException, InvalidKeySpecException, JoseException {
        NativeP384Scratch sc = NATIVE_P384_SCRATCH.get();
        if (sc.inUse) {
            return null;
        }
        sc.inUse = true;
        try {
            String[] x5uHeaders = new String[3];
            int[] dot1Arr = new int[3];
            int[] dot2Arr = new int[3];
            int[] plB64LenArr = new int[3];
            for (int i = 0; i < 3; i++) {
                String jws = chain.get(i);
                if (jws == null) {
                    return null;
                }
                int dot1 = jws.indexOf('.');
                int dot2 = dot1 > 0 ? jws.indexOf('.', dot1 + 1) : -1;
                if (dot1 <= 0 || dot1 > 1024 || dot2 <= dot1 || dot2 > MAX_NATIVE_JWS_INPUT_BYTES
                        || jws.indexOf('.', dot2 + 1) >= 0) {
                    return null;
                }
                int plLen = trimmedBase64UrlLen(jws, dot1 + 1, dot2);
                byte[] hdrBytes = plLen >= 0 ? decodeBase64UrlSliceOrNull(jws, 0, dot1) : null;
                if (hdrBytes == null) {
                    return null;
                }
                Map<String, Object> hdrMap = JsonUtil.parseJson(new String(hdrBytes, StandardCharsets.UTF_8));
                if (!ALGORITHM_TYPE.equals(hdrMap.get(HeaderParameterNames.ALGORITHM))
                        || hdrMap.containsKey(HeaderParameterNames.CRITICAL)
                        || hdrMap.containsKey("b64")) {
                    return null;
                }
                Object x5uObj = hdrMap.get(HeaderParameterNames.X509_URL);
                if (!(x5uObj instanceof String x5uStr)) {
                    return null;
                }
                x5uHeaders[i] = x5uStr;
                dot1Arr[i] = dot1;
                dot2Arr[i] = dot2;
                plB64LenArr[i] = plLen;
            }

            boolean signed = true;
            ECPublicKey currentKey = null;
            Map<String, Object> parsedPayload = null;
            for (int i = 0; i < 3; i++) {
                ECPublicKey expectedKey = parseKey(x5uHeaders[i]);
                if (currentKey == null) {
                    currentKey = expectedKey;
                } else if (!currentKey.equals(expectedKey)) {
                    signed = false;
                }
                byte[] spki120 = extractP384Spki120(currentKey);
                if (spki120 == null) {
                    return null;
                }
                byte[] msgBuf = sc.ensureMsgCapacity(dot2Arr[i]);
                int rc = verifyCompactEs384InScratch(chain.get(i), dot2Arr[i], spki120, sc, msgBuf, backend);
                if (rc < 0) {
                    return null;
                }
                if (rc == 0) {
                    signed = false;
                }
                byte[] plBytes = decodeBase64UrlBytesOrNull(msgBuf, dot1Arr[i] + 1, plB64LenArr[i]);
                if (plBytes == null) {
                    return null;
                }
                Server srv = Server.getInstance();
                if (i == 1 && !currentKey.equals(MOJANG_PUBLIC_KEY)
                        && (srv == null || !srv.netEaseMode || !currentKey.equals(NETEASE_PUBLIC_KEY))) {
                    signed = false;
                }
                parsedPayload = JsonUtil.parseJson(new String(plBytes, StandardCharsets.UTF_8));
                String identityPublicKey = JsonUtils.childAsType(parsedPayload, "identityPublicKey", String.class);
                currentKey = parseKey(identityPublicKey);
            }
            return new ChainValidationResult(signed, parsedPayload);
        } finally {
            sc.inUse = false;
        }
    }

    public static SecretKey getSecretKey(PrivateKey localPrivateKey, PublicKey remotePublicKey, byte[] token) throws InvalidKeyException {
        if (token != null && cn.nukkit.utils.nativeaccel.NukkitNative.isCryptoEnabled()) {
            cn.nukkit.utils.nativeaccel.NukkitNativeBackend backend =
                    cn.nukkit.utils.nativeaccel.NukkitNative.backend();
            byte[] spki120 = backend != null ? extractP384Spki120(remotePublicKey) : null;
            if (spki120 != null) {
                NativeP384Scratch sc = NATIVE_P384_SCRATCH.get();
                if (!sc.inUse) {
                    sc.inUse = true;
                    try {
                        if (extractP384PrivateScalar48(localPrivateKey, sc.priv48)
                                && backend.cryptoP384EcdhSha256(
                                        sc.priv48, spki120, 23, token, 0, token.length, sc.key32) == 0) {
                            return new SecretKeySpec(sc.key32, "AES");
                        }
                    } finally {
                        Arrays.fill(sc.priv48, (byte) 0);
                        Arrays.fill(sc.key32, (byte) 0);
                        sc.inUse = false;
                    }
                }
            }
        }
        byte[] sharedSecret = getEcdhSecret(localPrivateKey, remotePublicKey);

        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }

        digest.update(token);
        digest.update(sharedSecret);
        byte[] secretKeyBytes = digest.digest();
        return new SecretKeySpec(secretKeyBytes, "AES");
    }

    private static byte[] getEcdhSecret(PrivateKey localPrivateKey, PublicKey remotePublicKey) throws InvalidKeyException {
        KeyAgreement agreement;
        try {
            agreement = KeyAgreement.getInstance("ECDH");
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }

        agreement.init(localPrivateKey);
        agreement.doPhase(remotePublicKey, true);
        return agreement.generateSecret();
    }

    /**
     * which completes the encryption handshake.
     *
     * @param serverKeyPair used to sign the JWT
     * @param token         salt for the encryption handshake
     * @return signed JWS object
     * @throws JoseException invalid key pair provided
     */
    public static String createHandshakeJwt(KeyPair serverKeyPair, byte[] token) throws JoseException {
        if (serverKeyPair != null && token != null && cn.nukkit.utils.nativeaccel.NukkitNative.isCryptoEnabled()) {
            cn.nukkit.utils.nativeaccel.NukkitNativeBackend backend =
                    cn.nukkit.utils.nativeaccel.NukkitNative.backend();
            byte[] spki120 = backend != null ? extractP384Spki120(serverKeyPair.getPublic()) : null;
            if (spki120 != null) {
                NativeP384Scratch sc = NATIVE_P384_SCRATCH.get();
                if (!sc.inUse) {
                    sc.inUse = true;
                    try {
                        if (extractP384PrivateScalar48(serverKeyPair.getPrivate(), sc.priv48)) {
                            String x5u = Base64.getEncoder().encodeToString(spki120);
                            String salt = Base64.getEncoder().encodeToString(token);
                            Base64.Encoder b64Url = Base64.getUrlEncoder().withoutPadding();
                            String headerB64 = b64Url.encodeToString(
                                    ("{\"alg\":\"" + ALGORITHM_TYPE + "\",\"" + HeaderParameterNames.X509_URL + "\":\"" + x5u + "\"}")
                                            .getBytes(StandardCharsets.UTF_8));
                            String payloadB64 = b64Url.encodeToString(
                                    ("{\"salt\":\"" + salt + "\"}").getBytes(StandardCharsets.UTF_8));
                            String signingInput = headerB64 + "." + payloadB64;
                            int sigInLen = signingInput.length();
                            byte[] msgBuf = sc.ensureMsgCapacity(sigInLen);
                            if (copyAsciiRange(signingInput, 0, sigInLen, msgBuf)
                                    && backend.cryptoEs384Sign(msgBuf, 0, sigInLen, sc.priv48, sc.sig96) == 0) {
                                return signingInput + "." + b64Url.encodeToString(sc.sig96);
                            }
                        }
                    } finally {
                        Arrays.fill(sc.priv48, (byte) 0);
                        sc.inUse = false;
                    }
                }
            }
        }
        JsonWebSignature signature = new JsonWebSignature();
        signature.setAlgorithmHeaderValue(ALGORITHM_TYPE);
        signature.setHeader(
                HeaderParameterNames.X509_URL,
                Base64.getEncoder().encodeToString(serverKeyPair.getPublic().getEncoded())
        );
        signature.setKey(serverKeyPair.getPrivate());

        JwtClaims claims = new JwtClaims();
        claims.setClaim("salt", Base64.getEncoder().encodeToString(token));
        signature.setPayload(claims.toJson());

        return signature.getCompactSerialization();
    }

    /**
     * Generate 16 bytes of random data for the handshake token using a {@link SecureRandom}
     *
     * @return 16 byte token
     */
    public static byte[] generateRandomToken() {
        byte[] token = new byte[16];
        SECURE_RANDOM.nextBytes(token);
        return token;
    }

    /**
     * Mojang's public key used to verify the JWT during login.
     *
     * @return Mojang's public EC key
     */
    public static ECPublicKey getMojangPublicKey() {
        return MOJANG_PUBLIC_KEY;
    }

    @Deprecated
    public static ECPublicKey getOldMojangPublicKey() {
        return OLD_MOJANG_PUBLIC_KEY;
    }

    public static Cipher createCipher(boolean gcm, boolean encrypt, SecretKey key) {
        try {
            byte[] iv;
            String transformation;
            if (gcm) {
                iv = new byte[16];
                System.arraycopy(key.getEncoded(), 0, iv, 0, 12);
                iv[15] = 2;
                transformation = "AES/CTR/NoPadding";
            } else {
                iv = Arrays.copyOf(key.getEncoded(), 16);
                transformation = "AES/CFB8/NoPadding";
            }
            Cipher cipher = Cipher.getInstance(transformation);
            cipher.init(encrypt ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE, key, new IvParameterSpec(iv));
            return cipher;
        } catch (NoSuchAlgorithmException | NoSuchPaddingException | InvalidKeyException | InvalidAlgorithmParameterException e) {
            throw new AssertionError("Unable to initialize required encryption", e);
        }
    }
}
