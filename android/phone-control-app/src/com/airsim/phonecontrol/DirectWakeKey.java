package com.airsim.phonecontrol;

import java.io.InputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyStore;
import java.security.PublicKey;
import java.security.cert.X509Certificate;
import java.security.interfaces.ECPrivateKey;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.Date;
import javax.security.auth.x500.X500Principal;
import org.bouncycastle.asn1.x9.ECNamedCurveTable;
import org.bouncycastle.x509.X509V3CertificateGenerator;

/** Convert a locally selected Apple PKCS#8 P-256 key to an importable entry.
 * AndroidKeyStore requires a leaf certificate. This self-signed wrapper never
 * leaves the device and plays no part in TLS or APNs provider authentication. */
final class DirectWakeKey {
    @SuppressWarnings("deprecation")
    static KeyStore.PrivateKeyEntry read(InputStream in) throws Exception {
        byte[] buffer = new byte[4096];
        int size = 0;
        try {
            while (size < buffer.length) {
                int count = in.read(buffer, size, buffer.length - size);
                if (count < 0) break;
                if (count == 0) throw new IllegalArgumentException();
                size += count;
            }
            if (size == buffer.length) throw new IllegalArgumentException();
            String pem = new String(buffer, 0, size, StandardCharsets.US_ASCII).trim();
            String start = "-----BEGIN PRIVATE KEY-----", end = "-----END PRIVATE KEY-----";
            if (!pem.startsWith(start) || !pem.endsWith(end)) throw new IllegalArgumentException();
            byte[] der = Base64.getDecoder().decode(pem.substring(start.length(), pem.length()-end.length())
                    .replaceAll("\\s", ""));
            KeyFactory factory = KeyFactory.getInstance("EC");
            ECPrivateKey key;
            try { key = (ECPrivateKey) factory.generatePrivate(new PKCS8EncodedKeySpec(der)); }
            finally { Arrays.fill(der, (byte)0); }
            var curve = ECNamedCurveTable.getByName("prime256v1");
            if (!key.getParams().getOrder().equals(curve.getN()) || key.getS().signum() <= 0
                    || key.getS().compareTo(curve.getN()) >= 0) throw new IllegalArgumentException();
            var point = curve.getG().multiply(key.getS()).normalize();
            PublicKey pub = factory.generatePublic(new ECPublicKeySpec(new ECPoint(
                    point.getAffineXCoord().toBigInteger(), point.getAffineYCoord().toBigInteger()), key.getParams()));
            X509V3CertificateGenerator factory509 = new X509V3CertificateGenerator();
            X500Principal name = new X500Principal("CN=AirSIM local provider");
            factory509.setSerialNumber(BigInteger.ONE);
            factory509.setSubjectDN(name);
            factory509.setIssuerDN(name);
            factory509.setPublicKey(pub);
            factory509.setNotBefore(new Date(0));
            factory509.setNotAfter(new Date(4102444800000L));
            factory509.setSignatureAlgorithm("SHA256withECDSA");
            X509Certificate cert = factory509.generate(key);
            cert.verify(pub);
            return new KeyStore.PrivateKeyEntry(key, new X509Certificate[] { cert });
        } finally { Arrays.fill(buffer, (byte)0); }
    }
}
