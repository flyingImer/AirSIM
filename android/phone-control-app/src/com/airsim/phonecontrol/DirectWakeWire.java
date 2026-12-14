package com.airsim.phonecontrol;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** CryptoKit AES.GCM combined representation. Response AAD is the exact request box. */
final class DirectWakeWire {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static Cipher cipher(byte[] secret, String operation, int mode, byte[] nonce, String request) throws Exception {
        Mac hmac = Mac.getInstance("HmacSHA256");
        hmac.init(new SecretKeySpec(secret, "HmacSHA256"));
        byte[] key = hmac.doFinal(("AirSIM-C2-v1/" + operation).getBytes(StandardCharsets.UTF_8));
        Cipher aes = Cipher.getInstance("AES/GCM/NoPadding");
        aes.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
        Arrays.fill(key, (byte) 0);
        if (!request.isEmpty()) aes.updateAAD(request.getBytes(StandardCharsets.UTF_8));
        return aes;
    }

    static String open(byte[] secret, String operation, String box, String request) throws Exception {
        if (box.length() > 8192) throw new IllegalArgumentException();
        byte[] all = Base64.getDecoder().decode(box);
        if (all.length < 28) throw new IllegalArgumentException();
        Cipher aes = cipher(secret, operation, Cipher.DECRYPT_MODE, Arrays.copyOf(all, 12), request);
        return new String(aes.doFinal(all, 12, all.length - 12), StandardCharsets.UTF_8);
    }

    static String seal(byte[] secret, String operation, String text, String request) throws Exception {
        byte[] nonce = new byte[12];
        RANDOM.nextBytes(nonce);
        Cipher aes = cipher(secret, operation, Cipher.ENCRYPT_MODE, nonce, request);
        byte[] data = aes.doFinal(text.getBytes(StandardCharsets.UTF_8));
        byte[] all = Arrays.copyOf(nonce, nonce.length + data.length);
        System.arraycopy(data, 0, all, nonce.length, data.length);
        return Base64.getEncoder().encodeToString(all);
    }
}
