package com.airsim.phonecontrol;

import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.security.Signature;
import java.util.Base64;
import java.util.UUID;

/**
 * C2 payload, call admission and signing core. No Android dependencies.
 * One peer, one SIM, one live inbound Telecom call. Feed only trusted local events.
 * A Request identifies the registration snapshot, never authorization to answer.
 */
final class DirectWake {
    static final class Request {
        final String kind, topic, json;
        final long revision;
        final UUID call;
        final long generation, deadline;
        final int priority = 10, expiration = 0;
        private Request(String kind, String topic, String json, long revision,
                        UUID call, long generation, long deadline) {
            this.kind = kind; this.topic = topic; this.json = json;
            this.revision = revision; this.call = call; this.generation = generation;
            this.deadline = deadline;
        }
    }

    static boolean validToken(String token) {
        return token != null && token.length() % 2 == 0 && token.matches("[a-f0-9]{32,512}");
    }

    static String destination(String environment, String token) {
        if (!validToken(token)) throw new IllegalArgumentException();
        return switch (environment) {
            case "sandbox" -> "https://api.sandbox.push.apple.com/3/device/" + token;
            case "production" -> "https://api.push.apple.com/3/device/" + token;
            default -> throw new IllegalArgumentException();
        };
    }

    static java.util.Map<String,String> headers(Request r, String jwt) {
        return java.util.Map.of("authorization", "bearer " + jwt, "content-type", "application/json",
                "apns-push-type", r.kind, "apns-topic", r.topic,
                "apns-expiration", Integer.toString(r.expiration), "apns-priority", Integer.toString(r.priority));
    }

    static boolean acceptsRegistration(String expectedAgent, String expectedBundle, String environment,
                                       long previous, String agent, String bundle, String env, long revision,
                                       String voice, String alert, String enabled) {
        return expectedAgent.equals(agent) && expectedBundle.equals(bundle) && environment.equals(env)
            && revision > previous && revision < Long.MAX_VALUE
            && ("1".equals(enabled) || ("0".equals(enabled) && voice.isEmpty() && alert.isEmpty()))
            && (voice.isEmpty() || validToken(voice)) && (alert.isEmpty() || validToken(alert));
    }

    private final String bundle, agent;
    private long revision;
    private boolean voice, alerts;
    private Request live;
    DirectWake(String bundle, String agent) {
        if (!bundle.matches("[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+") ||
            !agent.matches("android-[a-f0-9]{24}")) throw new IllegalArgumentException();
        this.bundle = bundle; this.agent = agent;
    }

    // Monotonic *local* version of the paired token snapshot. No peer-controlled revisions.
    synchronized void replaceRegistration(boolean hasVoip, boolean hasAlert) {
        ++revision; voice = hasVoip; alerts = hasAlert; live = null;
    }

    // Alert-only rotation must not invalidate a VoIP offer during a cold launch.
    synchronized void refreshRegistration(boolean hasVoip, boolean hasAlert, boolean voiceChanged) {
        if (voiceChanged) replaceRegistration(hasVoip, hasAlert);
        else alerts = hasAlert;
    }

    // receivedAt / deadline use epoch seconds for the wire. Dispatch also checks
    // a monotonic local deadline. Capture on first ring, never extend on retry.
    synchronized Request incoming(UUID telecom, long generation, long receivedAt,
                                  long now, boolean stillRinging) {
        if (!voice || telecom == null || generation < 1 || !stillRinging ||
            receivedAt > now || now >= receivedAt + 25 || live != null) return null;
        long deadline = receivedAt + 25;
        String json = "{\"aps\":{\"content-available\":1},\"event\":\"incoming_call\",\"direct_wake\":true,"
            + "\"agent_id\":\"" + agent + "\",\"call_id\":\"" + telecom + "\","
            + "\"call_uuid\":\"" + telecom + "\",\"generation\":" + generation
            + ",\"expires_at\":" + deadline + "}";
        live = new Request("voip", bundle + ".voip", json, revision, telecom, generation, deadline);
        return live;
    }

    synchronized boolean matches(UUID id, UUID uuid, long gen, String peer, UUID current,
                                 boolean ringing, long now) {
        return voice && live != null && live.revision == revision && live.generation == gen
            && agent.equals(peer) && live.call.equals(id) && live.call.equals(uuid)
            && live.call.equals(current) && ringing && now < live.deadline;
    }

    synchronized void ended(UUID id, long generation) {
        if (live != null && live.call.equals(id) && live.generation == generation) live = null;
    }

    // Call at first delivery only. Deliberately has no input parameter for SMS content.
    synchronized Request smsNotice() {
        if (!alerts) return null;
        return new Request("alert", bundle,
            "{\"event\":\"incoming_sms\",\"aps\":{\"alert\":{\"title\":\"AirSIM\",\"body\":\"有新短信，点按查看\"},\"sound\":\"default\"}}",
            revision, null, 0, 0);
    }

    synchronized void unregistered(Request r) {
        if (r.revision != revision) return; // Late HTTP 410 for a superseded registration.
        if (r.kind.equals("voip")) { voice = false; live = null; }
        if (r.kind.equals("alert")) alerts = false;
    }

    private static String b64(byte[] x) { return Base64.getUrlEncoder().withoutPadding().encodeToString(x); }
    private static byte[] bytes(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    // PrivateKey may be a key handle. Do not package a signing key in an APK.
    // The caller caches per signing configuration for 45 minutes.
    static String jwt(PrivateKey key, String kid, String team, long now) throws Exception {
        if (!kid.matches("[A-Z0-9]{10}") || !team.matches("[A-Z0-9]{10}") || now < 0)
            throw new IllegalArgumentException();
        String input = b64(bytes("{\"alg\":\"ES256\",\"kid\":\"" + kid + "\"}")) + "."
            + b64(bytes("{\"iss\":\"" + team + "\",\"iat\":" + now + "}"));
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(key);
        signer.update(bytes(input));
        return input + "." + b64(joseP256(signer.sign()));
    }

    // Only parses the trusted P-256 Signer's DER output. JWT needs fixed-width R || S.
    private static byte[] joseP256(byte[] der) {
        if (der.length < 8 || der.length > 72 || der[0] != 48 || der[1] != der.length-2)
            throw new IllegalArgumentException();
        byte[] out = new byte[64]; int pos = 2;
        for (int end = 32; end <= 64; end += 32) {
            if (pos + 2 > der.length || der[pos++] != 2) throw new IllegalArgumentException();
            int n = der[pos++] & 255;
            if (n < 1 || n > 33 || pos + n > der.length || der[pos] < 0)
                throw new IllegalArgumentException();
            if (n == 33) {
                if (der[pos++] != 0) throw new IllegalArgumentException();
                --n;
            }
            System.arraycopy(der, pos, out, end - n, n);
            pos += n;
        }
        if (pos != der.length) throw new IllegalArgumentException();
        return out;
    }
}
