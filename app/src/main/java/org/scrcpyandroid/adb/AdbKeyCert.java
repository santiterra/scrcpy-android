package org.scrcpyandroid.adb;

import android.annotation.SuppressLint;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.NoSuchAlgorithmException;
import java.security.Principal;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509ExtendedKeyManager;
import javax.net.ssl.X509TrustManager;

/**
 * Pure-Java ASN.1 DER builder for self-signed X.509 v3 certificates and
 * client {@link SSLContext} instances used by ADB over TLS and ADB pairing.
 */
public final class AdbKeyCert {

    // SHA256withRSA OID: 1.2.840.113549.1.1.11
    private static final byte[] OID_SHA256_WITH_RSA = new byte[] {
            0x2A, (byte) 0x86, 0x48, (byte) 0x86, (byte) 0xF7, 0x0D, 0x01, 0x01, 0x0B
    };
    // Common Name (CN) OID: 2.5.4.3
    private static final byte[] OID_COMMON_NAME = new byte[] {
            0x55, 0x04, 0x03
    };
    // BasicConstraints OID: 2.5.29.19
    private static final byte[] OID_BASIC_CONSTRAINTS = new byte[] {
            0x55, 0x1D, 0x13
    };

    private static final long ONE_DAY_MS = 86_400_000L;
    private static final long TEN_YEARS_MS = 10L * 365L * ONE_DAY_MS;

    public static boolean isTls13Supported() {
        return android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q;
    }

    /**
     * Generates a self-signed X.509 v3 certificate ({@code SHA256withRSA}) for {@code keyPair}.
     */
    public static X509Certificate generateSelfSignedCert(KeyPair keyPair, String commonName, long nowMs)
            throws GeneralSecurityException {
        if (keyPair == null || keyPair.getPrivate() == null || keyPair.getPublic() == null) {
            throw new GeneralSecurityException("KeyPair must contain both public and private keys");
        }
        String cn = (commonName == null || commonName.trim().isEmpty()) ? "adb" : commonName.trim();

        byte[] tbsCert = buildTbsCertificate(keyPair, cn, nowMs);
        byte[] sigAlg = buildSha256WithRsaAlgorithmId();

        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(keyPair.getPrivate());
        signer.update(tbsCert);
        byte[] signatureBytes = signer.sign();

        byte[] signatureBitString = derBitString(signatureBytes);
        byte[] certDer = derSequence(tbsCert, sigAlg, signatureBitString);

        CertificateFactory factory = CertificateFactory.getInstance("X.509");
        return (X509Certificate) factory.generateCertificate(new ByteArrayInputStream(certDer));
    }

    /**
     * Builds a client {@link SSLContext} configured with the given certificate/private key pair
     * and ADB's permissive server trust policy (peer authentication happens at the ADB layer).
     */
    @SuppressLint({"CustomX509TrustManager", "TrustAllX509TrustManager"})
    public static SSLContext createClientSslContext(KeyPair keyPair, X509Certificate cert)
            throws GeneralSecurityException {
        if (keyPair == null || keyPair.getPrivate() == null || cert == null) {
            throw new GeneralSecurityException("KeyPair and certificate are required");
        }
        final String alias = "adb";
        final X509Certificate[] chain = new X509Certificate[] { cert };
        final PrivateKey privateKey = keyPair.getPrivate();

        X509ExtendedKeyManager keyManager = new X509ExtendedKeyManager() {
            @Override
            public String[] getClientAliases(String keyType, Principal[] issuers) {
                return matchesKeyType(keyType) ? new String[] { alias } : null;
            }

            @Override
            public String chooseClientAlias(String[] keyTypes, Principal[] issuers, Socket socket) {
                return matchesAnyKeyType(keyTypes) ? alias : null;
            }

            @Override
            public String chooseEngineClientAlias(String[] keyTypes, Principal[] issuers, SSLEngine engine) {
                return matchesAnyKeyType(keyTypes) ? alias : null;
            }

            @Override
            public String[] getServerAliases(String keyType, Principal[] issuers) {
                return null;
            }

            @Override
            public String chooseServerAlias(String keyType, Principal[] issuers, Socket socket) {
                return null;
            }

            @Override
            public X509Certificate[] getCertificateChain(String requestedAlias) {
                return alias.equals(requestedAlias) ? chain.clone() : null;
            }

            @Override
            public PrivateKey getPrivateKey(String requestedAlias) {
                return alias.equals(requestedAlias) ? privateKey : null;
            }

            private boolean matchesKeyType(String keyType) {
                if (keyType == null) {
                    return true;
                }
                String alg = privateKey.getAlgorithm();
                if (keyType.equalsIgnoreCase(alg)) {
                    return true;
                }
                if ("RSA".equalsIgnoreCase(alg) && ("RSA_PSS".equalsIgnoreCase(keyType) || "RSASSA-PSS".equalsIgnoreCase(keyType))) {
                    return true;
                }
                return false;
            }

            private boolean matchesAnyKeyType(String[] keyTypes) {
                if (keyTypes == null || keyTypes.length == 0) {
                    return true;
                }
                for (String keyType : keyTypes) {
                    if (matchesKeyType(keyType)) {
                        return true;
                    }
                }
                return false;
            }
        };

        X509TrustManager trustManager = new X509TrustManager() {
            @Override
            public void checkClientTrusted(X509Certificate[] certs, String authType) {
            }

            @Override
            public void checkServerTrusted(X509Certificate[] certs, String authType) {
            }

            @Override
            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        };

        SSLContext sslContext;
        try {
            sslContext = SSLContext.getInstance("TLSv1.3");
        } catch (NoSuchAlgorithmException e) {
            sslContext = SSLContext.getInstance("TLS");
        }
        sslContext.init(
                new KeyManager[] { keyManager },
                new TrustManager[] { trustManager },
                new SecureRandom());
        return sslContext;
    }

    private static byte[] buildTbsCertificate(KeyPair keyPair, String commonName, long nowMs)
            throws GeneralSecurityException {
        // [0] EXPLICIT Version ::= INTEGER { v3(2) }
        byte[] version = derExplicitTag(0xA0, derInteger(BigInteger.valueOf(2)));

        // Positive serial number
        BigInteger serial = new BigInteger(63, new SecureRandom());
        if (serial.signum() <= 0) {
            serial = BigInteger.ONE;
        }
        byte[] serialNumber = derInteger(serial);

        byte[] signature = buildSha256WithRsaAlgorithmId();
        byte[] name = buildCommonName(commonName);

        long notBeforeMs = nowMs - ONE_DAY_MS;
        long notAfterMs = nowMs + TEN_YEARS_MS;
        byte[] validity = derSequence(derTime(notBeforeMs), derTime(notAfterMs));

        byte[] spki = keyPair.getPublic().getEncoded();
        if (spki == null || spki.length == 0) {
            throw new GeneralSecurityException("Public key encoding is empty");
        }

        // [3] EXPLICIT Extensions: BasicConstraints (CA:FALSE)
        byte[] basicConstraintsExt = derSequence(
                derOid(OID_BASIC_CONSTRAINTS),
                derOctetString(derSequence()));
        byte[] extensions = derExplicitTag(0xA3, derSequence(basicConstraintsExt));

        return derSequence(version, serialNumber, signature, name, validity, name, spki, extensions);
    }

    private static byte[] buildSha256WithRsaAlgorithmId() {
        return derSequence(derOid(OID_SHA256_WITH_RSA), new byte[] { 0x05, 0x00 });
    }

    private static byte[] buildCommonName(String commonName) {
        byte[] cnBytes = commonName.getBytes(StandardCharsets.UTF_8);
        byte[] attrTypeAndValue = derSequence(derOid(OID_COMMON_NAME), derTag(0x0C, cnBytes));
        byte[] rdn = derTag(0x31, attrTypeAndValue);
        return derSequence(rdn);
    }

    private static byte[] derTime(long epochMs) {
        TimeZone utc = TimeZone.getTimeZone("UTC");
        Calendar cal = Calendar.getInstance(utc, Locale.US);
        cal.setTimeInMillis(epochMs);
        int year = cal.get(Calendar.YEAR);
        Date date = new Date(epochMs);
        if (year >= 1950 && year <= 2049) {
            SimpleDateFormat fmt = new SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US);
            fmt.setTimeZone(utc);
            return derTag(0x17, fmt.format(date).getBytes(StandardCharsets.US_ASCII));
        }
        SimpleDateFormat fmt = new SimpleDateFormat("yyyyMMddHHmmss'Z'", Locale.US);
        fmt.setTimeZone(utc);
        return derTag(0x18, fmt.format(date).getBytes(StandardCharsets.US_ASCII));
    }

    private static byte[] derInteger(BigInteger value) {
        return derTag(0x02, value.toByteArray());
    }

    private static byte[] derOid(byte[] oidBody) {
        return derTag(0x06, oidBody);
    }

    private static byte[] derOctetString(byte[] content) {
        return derTag(0x04, content);
    }

    private static byte[] derBitString(byte[] content) {
        byte[] withUnusedBits = new byte[content.length + 1];
        withUnusedBits[0] = 0x00;
        System.arraycopy(content, 0, withUnusedBits, 1, content.length);
        return derTag(0x03, withUnusedBits);
    }

    private static byte[] derExplicitTag(int tag, byte[] inner) {
        return derTag(tag, inner);
    }

    private static byte[] derSequence(byte[]... parts) {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try {
            for (byte[] part : parts) {
                body.write(part);
            }
        } catch (IOException impossible) {
            throw new IllegalStateException(impossible);
        }
        return derTag(0x30, body.toByteArray());
    }

    private static byte[] derTag(int tag, byte[] content) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(content.length + 6);
        out.write(tag);
        writeDerLength(out, content.length);
        out.write(content, 0, content.length);
        return out.toByteArray();
    }

    private static void writeDerLength(ByteArrayOutputStream out, int length) {
        if (length < 0x80) {
            out.write(length);
        } else if (length <= 0xFF) {
            out.write(0x81);
            out.write(length);
        } else if (length <= 0xFFFF) {
            out.write(0x82);
            out.write((length >>> 8) & 0xFF);
            out.write(length & 0xFF);
        } else if (length <= 0xFFFFFF) {
            out.write(0x83);
            out.write((length >>> 16) & 0xFF);
            out.write((length >>> 8) & 0xFF);
            out.write(length & 0xFF);
        } else {
            out.write(0x84);
            out.write((length >>> 24) & 0xFF);
            out.write((length >>> 16) & 0xFF);
            out.write((length >>> 8) & 0xFF);
            out.write(length & 0xFF);
        }
    }
}
