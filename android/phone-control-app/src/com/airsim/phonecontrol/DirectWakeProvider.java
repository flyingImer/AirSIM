package com.airsim.phonecontrol;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.SystemClock;
import android.security.keystore.KeyProperties;
import android.security.keystore.KeyProtection;
import android.telecom.Call;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.util.Arrays;
import java.util.HashMap;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import org.json.JSONObject;

/** One Standalone Android, one explicitly authorized VoWLAN pairing. No Relay client. */
final class DirectWakeProvider {
    private static final String STORE = "direct-wake-v1";
    private static final String PREFIX = "airsim.c2.sign.";
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private static final HashMap<DirectWake.Request,Runnable> active = new HashMap<>();
    private static DirectWakeHttp http;
    private static DirectWake policy;
    private static String cachedJWT, currentVoice = "", currentAlert = "";
    private static long issuedAt, liveUntil;
    private static UUID ringing;
    private static String last = "";

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(STORE, Context.MODE_PRIVATE);
    }

    private static KeyStore keys() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        return store;
    }

    private static String alias(SharedPreferences p) { return PREFIX + p.getString("key", ""); }

    private static VoWLANPairingStore.Record peer(Context c) {
        if (Build.VERSION.SDK_INT < 34 || !RuntimeMode.isStandalone(c)) return null;
        var registration = new StandaloneAgentStore(c).registration();
        if (registration == null || !registration.optBoolean("local_mode", false)
                || registration.optBoolean("cloud_enabled", true)) return null;
        var records = VoWLANPairingStore.records(c);
        return records.size() == 1 ? records.get(0) : null;
    }

    private static boolean bound(SharedPreferences p, VoWLANPairingStore.Record record) {
        return record != null && p.contains("key") && record.id().equals(p.getString("peer", ""))
                && record.createdAtMillis() == p.getLong("created", -1);
    }

    // Called only by the local file picker. Stage a fresh alias so a failed
    // import cannot destroy an existing working credential.
    static synchronized void install(Context c, String team, String kid, String bundle,
                                     String env, InputStream file) throws Exception {
        var record = peer(c);
        if (record == null || !team.matches("[A-Z0-9]{10}") || !kid.matches("[A-Z0-9]{10}")
                || !("sandbox".equals(env) || "production".equals(env))) throw new IllegalArgumentException();
        var next = new DirectWake(bundle, AndroidAgentIdentity.agentID(c));
        var entry = DirectWakeKey.read(file);
        var store = keys();
        var p = prefs(c);
        String old = alias(p);
        String id = UUID.randomUUID().toString();
        String staged = PREFIX + id;
        boolean saved = false;
        try {
            store.setEntry(staged, entry, new KeyProtection.Builder(KeyProperties.PURPOSE_SIGN)
                    .setDigests(KeyProperties.DIGEST_SHA256).build());
            PrivateKey handle = (PrivateKey) store.getKey(staged, null);
            if (handle == null || handle.getEncoded() != null) throw new IllegalStateException();
            long now = System.currentTimeMillis()/1000;
            String jwt = DirectWake.jwt(handle, kid, team, now);
            long prior = bound(p, record) ? p.getLong("revision", 0) : 0;
            if (!p.edit().clear().putString("key", id).putString("team", team).putString("kid", kid)
                    .putString("bundle", bundle).putString("environment", env).putLong("revision", prior)
                    .putString("peer", record.id()).putLong("created", record.createdAtMillis()).commit())
                throw new IllegalStateException();
            saved = true;
            reset();
            policy = next;
            cachedJWT = jwt;
            issuedAt = now;
            if (store.containsAlias(old)) store.deleteEntry(old);
        } finally {
            if (!saved && store.containsAlias(staged)) store.deleteEntry(staged);
        }
    }

    private static void reset() {
        active.values().forEach(Runnable::run);
        active.clear();
        policy = null;
        cachedJWT = null;
        currentVoice = currentAlert = last = "";
        ringing = null;
        liveUntil = 0;
    }

    static synchronized void remove(Context c) throws Exception {
        reset();
        boolean removed = prefs(c).edit().clear().commit();
        KeyStore store = keys();
        for (String name : java.util.Collections.list(store.aliases())) {
            if (name.startsWith(PREFIX)) store.deleteEntry(name);
        }
        if (!removed) throw new IllegalStateException();
    }

    static synchronized String status(Context c) {
        var p = prefs(c);
        if (!p.contains("key")) return "关闭 · 未导入密钥";
        if (!bound(p, peer(c))) return "已暂停 · 需要原来的一对一纯本地配对";
        String state = p.contains("box") ? "来电 " + (p.getBoolean("voice", false) ? "已登记" : "未登记")
                + " · 短信 " + (p.getBoolean("alert", false) ? "已登记" : "未登记") : "等待 iPhone 登记";
        return p.getString("bundle", "") + " · " + p.getString("environment", "") + "\n" + state
                + (last.isEmpty() ? "" : "\n" + last);
    }

    /** Invoked only after the existing HMAC, timestamp and nonce checks. */
    static synchronized String control(Context c, VoWLANPairingStore.Record matched,
                                       String operation, byte[] body) throws Exception {
        SharedPreferences p = prefs(c);
        if (!bound(p, matched) || !bound(p, peer(c))) throw new IllegalArgumentException();
        byte[] secret = matched.secretCopy();
        try {
            String box = new JSONObject(new String(body, StandardCharsets.UTF_8)).getString("box");
            JSONObject fields = new JSONObject(DirectWakeWire.open(secret, operation, box, ""));
            String agent = AndroidAgentIdentity.agentID(c);
            String reply;
            if ("register".equals(operation)) {
                long revision = Long.parseLong(fields.getString("revision"));
                String voice = fields.getString("voice"), alert = fields.getString("alert");
                if (!DirectWake.acceptsRegistration(agent, p.getString("bundle",""), p.getString("environment",""),
                        p.getLong("revision",0), fields.getString("agent"), fields.getString("bundle"),
                        fields.getString("environment"), revision, voice, alert, fields.getString("enabled")))
                    throw new IllegalArgumentException();
                var edit = p.edit().putLong("revision", revision)
                        .putBoolean("voice", !voice.isEmpty()).putBoolean("alert", !alert.isEmpty());
                if ("1".equals(fields.getString("enabled"))) edit.putString("box", box);
                else edit.remove("box");
                if (!edit.commit()) throw new IllegalStateException();
                update(c, p, voice, alert);
                reply = "{\"accepted\":\"1\"}";
            } else if ("resolve".equals(operation)) {
                String id = fields.getString("call_id");
                if (policy == null || ringing == null || SystemClock.elapsedRealtime() >= liveUntil
                        || !ringing.toString().equals(id) || !id.equals(fields.getString("call_uuid"))
                        || !policy.matches(ringing, ringing, fields.getLong("generation"), fields.getString("agent"),
                            ringing, CallRepository.state(id) == Call.STATE_RINGING, System.currentTimeMillis()/1000))
                    throw new IllegalArgumentException();
                reply = StandaloneAgentGateway.get(c).directWakeSnapshot(id);
            } else throw new IllegalArgumentException();
            return new JSONObject().put("box", DirectWakeWire.seal(secret, operation, reply, box)).toString();
        } finally { Arrays.fill(secret, (byte)0); }
    }

    private static void update(Context c, SharedPreferences p, String voice, String alert) {
        if (policy == null) policy = new DirectWake(p.getString("bundle",""), AndroidAgentIdentity.agentID(c));
        if (currentVoice.equals(voice) && currentAlert.equals(alert)) return;
        if (!voice.equals(currentVoice)) {
            active.forEach((r,cancel) -> { if (r.call != null) cancel.run(); });
            ringing = null;
        }
        if (!alert.equals(currentAlert)) active.forEach((r,cancel) -> { if (r.call == null) cancel.run(); });
        policy.refreshRegistration(!voice.isEmpty(), !alert.isEmpty(), !voice.equals(currentVoice));
        currentVoice = voice;
        currentAlert = alert;
    }

    private static boolean load(Context c) throws Exception {
        var p = prefs(c);
        if (!p.contains("box")) return false;
        var record = peer(c);
        if (!bound(p, record)) { reset(); return false; }
        if (policy == null) {
            byte[] secret = record.secretCopy();
            try {
                var fields = new JSONObject(DirectWakeWire.open(secret,"register",p.getString("box",""),""));
                update(c, p, p.getBoolean("voice",false) ? fields.getString("voice") : "",
                        p.getBoolean("alert",false) ? fields.getString("alert") : "");
            } finally { Arrays.fill(secret,(byte)0); }
        }
        return true;
    }

    static void call(Context c, JSONObject event) {
        if (Build.VERSION.SDK_INT < 34) return;
        String id = event.optString("call_id","");
        boolean incoming = "incoming".equals(event.optString("direction"))
                && "incoming".equals(event.optString("state"));
        enqueue(c, id, incoming);
    }

    static void sms(Context c) {
        if (Build.VERSION.SDK_INT >= 34) enqueue(c, null, false);
    }

    private static void enqueue(Context c, String id, boolean incoming) {
        long now = System.currentTimeMillis()/1000, elapsed = SystemClock.elapsedRealtime();
        WORKER.execute(() -> {
            try { dispatch(c, id, incoming, now, elapsed); }
            catch (Exception | LinkageError unavailable) {
                synchronized (DirectWakeProvider.class) { last = "发送失败 · 请检查密钥及网络"; }
            }
        });
    }

    private static synchronized void dispatch(Context c, String id, boolean incoming,
                                               long received, long elapsed) throws Exception {
        if (!load(c)) return;
        DirectWake.Request r;
        if (id == null) {
            r = policy.smsNotice();
        } else {
            UUID uuid = UUID.fromString(id);
            if (!incoming || CallRepository.state(id) != Call.STATE_RINGING) {
                if (uuid.equals(ringing)) {
                    policy.ended(uuid, 1);
                    ringing = null;
                    active.forEach((req,cancel) -> { if (uuid.equals(req.call)) cancel.run(); });
                }
                return;
            }
            r = policy.incoming(uuid, 1, received, System.currentTimeMillis()/1000, true);
            if (r != null) { ringing = uuid; liveUntil = elapsed + 25000; }
        }
        if (r == null) return;
        var p = prefs(c);
        long now = System.currentTimeMillis()/1000;
        if (cachedJWT == null || now < issuedAt || now - issuedAt >= 2700) {
            PrivateKey key = (PrivateKey) keys().getKey(alias(p), null);
            cachedJWT = DirectWake.jwt(key, p.getString("kid",""), p.getString("team",""), now);
            issuedAt = now;
        }
        if (http == null) http = new DirectWakeHttp(c.getApplicationContext());
        if (!bound(p, peer(c)) || SystemClock.elapsedRealtime() - elapsed >= 25000) return;
        if (id != null && (CallRepository.state(id) != Call.STATE_RINGING
                || System.currentTimeMillis()/1000 >= r.deadline)) return;
        String token = id == null ? currentAlert : currentVoice;
        active.put(r, http.send(r, p.getString("environment",""), token, cachedJWT,
                code -> complete(c, r, token, code)));
    }

    private static synchronized void complete(Context c, DirectWake.Request r, String token, int code) {
        if (active.remove(r) == null || policy == null) return;
        boolean voice = r.call != null;
        if (!token.equals(voice ? currentVoice : currentAlert)) return;
        last = (voice ? "来电" : "短信") + (code > 0 ? " · APNs HTTP " + code : " · 网络失败或已取消");
        if (code == 410) {
            policy.unregistered(r);
            prefs(c).edit().putBoolean(voice ? "voice" : "alert",false).apply();
            if (voice) { currentVoice = ""; ringing = null; }
            else currentAlert = "";
        }
    }
}
