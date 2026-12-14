package com.airsim.phonecontrol;

import android.content.Context;
import java.io.ByteArrayInputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.json.JSONObject;

/** JVM integration. Replace Android services and network only. No live APNs credentials. */
public final class ProviderTest {
    private static final Context PHONE = new Context();
    private static final String BUNDLE = "example.test.two";
    private static final String VOICE = "a".repeat(64), ALERT = "b".repeat(64);
    private static int checks;

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("C2 check " + (checks + 1));
        checks++;
    }

    private static String exchange(String operation, JSONObject object) throws Exception {
        var peer = VoWLANPairingStore.PHONE;
        String box = DirectWakeWire.seal(peer.secretCopy(),operation,object.toString(),"");
        String response = DirectWakeProvider.control(PHONE,peer,operation,
                new JSONObject().put("box", box).toString().getBytes(StandardCharsets.UTF_8));
        return DirectWakeWire.open(peer.secretCopy(),operation,new JSONObject(response).getString("box"),box);
    }
    private static void rejected(String operation, JSONObject object) throws Exception {
        try { exchange(operation,object); throw new AssertionError("accepted invalid " + operation); }
        catch (IllegalArgumentException expected) { checks++; }
    }
    private static JSONObject registration(long revision, String voice, String alert) {
        return new JSONObject().put("revision",Long.toString(revision)).put("bundle",BUNDLE)
                .put("agent", AndroidAgentIdentity.agentID(PHONE)).put("environment","sandbox")
                .put("voice",voice).put("alert",alert).put("enabled","1");
    }

    private static void set(String name, Object value) throws Exception {
        Field f = DirectWakeProvider.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(null,value);
    }

    private static void event(String id, boolean incoming) throws Exception {
        Method m = DirectWakeProvider.class.getDeclaredMethod("dispatch",Context.class,String.class,
                boolean.class,long.class,long.class);
        m.setAccessible(true);
        m.invoke(null,PHONE,id,incoming,System.currentTimeMillis()/1000,android.os.SystemClock.now);
    }

    public static void main(String[] args) throws Exception {
        var generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        var pair = generator.generateKeyPair();
        String pem = "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded()) + "\n-----END PRIVATE KEY-----";
        var entry = DirectWakeKey.read(new ByteArrayInputStream(pem.getBytes(StandardCharsets.US_ASCII)));
        check(entry.getCertificate().getPublicKey().equals(pair.getPublic()));
        check(DirectWake.jwt(entry.getPrivateKey(),"TESTKEY000","TESTTEAM00",10).split("\\.").length == 3);
        try {
            DirectWakeKey.read(new ByteArrayInputStream(new byte[5000]));
            throw new AssertionError("oversized key");
        } catch (IllegalArgumentException expected) { checks++; }
        check(VoWLANControlPolicy.allowed("POST","/api/push/direct-register"));
        check(!VoWLANControlPolicy.allowed("GET","/api/push/direct-register"));
        check(VoWLANControlPolicy.allowed("POST","/api/push/direct-resolve"));
        var p = PHONE.getSharedPreferences("direct-wake-v1",0);
        rejected("register",registration(1,VOICE,ALERT));
        p.edit().putString("peer","paired").putLong("created",5).putString("bundle",BUNDLE)
                .putString("environment","sandbox").putString("key","test").commit();
        set("cachedJWT","fixture");
        set("issuedAt",System.currentTimeMillis()/1000);
        check(exchange("register",registration(1,VOICE,ALERT)).equals("{\"accepted\":\"1\"}"));
        check(!p.getAll().toString().contains(VOICE) && !p.getAll().toString().contains(ALERT));
        rejected("register",registration(1,VOICE,ALERT));
        rejected("register",registration(2,VOICE,ALERT).put("bundle","other.bundle"));
        VoWLANPairingStore.multiple = true;
        rejected("register",registration(2,VOICE,ALERT));
        VoWLANPairingStore.multiple = false;
        // Simulate losing the in-memory policy on process restart.
        set("policy",null); set("currentVoice",""); set("currentAlert","");
        String id = UUID.randomUUID().toString();
        CallRepository.id = id;
        event(id,false);
        check(DirectWakeHttp.count == 0);
        event(id,true); event(id,true); event(null,false);
        check(DirectWakeHttp.count == 2);
        JSONObject resolve = new JSONObject().put("agent",AndroidAgentIdentity.agentID(PHONE))
                .put("call_id",id).put("call_uuid",id).put("generation","1");
        check(exchange("resolve",resolve).equals(id));
        rejected("resolve", resolve.put("generation","2"));
        resolve.put("generation","1");
        exchange("register",registration(2,VOICE,"c".repeat(64)));
        check(exchange("resolve",resolve).equals(id));
        android.os.SystemClock.now = 25001;
        rejected("resolve",resolve);
        android.os.SystemClock.now = 0;
        CallRepository.id = "";
        rejected("resolve",resolve);
        event(id,false);
        CallRepository.id = id;
        rejected("resolve",resolve);
        exchange("register",registration(3,"","").put("enabled","0"));
        event(id,true); event(null,false);
        check(DirectWakeHttp.count == 2 && !p.contains("box"));
        rejected("register",registration(2,VOICE,ALERT));
        StandaloneAgentStore.local = false;
        rejected("register",registration(4,VOICE,ALERT));
        // v0.9.11 replaces the previous secret when the same installation
        // pairs again. A replacement does not inherit provider authority.
        StandaloneAgentStore.local = true;
        exchange("register",registration(4,VOICE,ALERT));
        VoWLANPairingStore.current = new VoWLANPairingStore.Record("rotated",6);
        rejected("register",registration(5,VOICE,ALERT));
        event(id,true); event(null,false);
        check(DirectWakeHttp.count == 2);
        VoWLANPairingStore.current = new VoWLANPairingStore.Record("paired",7);
        rejected("register",registration(5,VOICE,ALERT));
        event(id,true); event(null,false);
        check(DirectWakeHttp.count == 2);
        System.out.println("DirectWakeProvider passed " + checks + " checks (fake device and transport)");
    }
}

final class AndroidAgentIdentity {
    static String agentID(Context c) { return "android-123456abcdef123456abcdef"; }
}
final class RuntimeMode { static boolean isStandalone(Context c) { return true; } }
final class StandaloneAgentStore {
    static boolean local = true;
    StandaloneAgentStore(Context c) {}
    JSONObject registration() { return new JSONObject().put("local_mode",local).put("cloud_enabled",!local); }
}
final class VoWLANPairingStore {
    static final Record PHONE = new Record("paired",5);
    static Record current = PHONE;
    static boolean multiple;
    record Record(String id,long createdAtMillis) { byte[] secretCopy() { return new byte[32]; } }
    static List<Record> records(Context c) { return multiple ? List.of(PHONE,PHONE) : List.of(current); }
}
final class CallRepository {
    static String id;
    static int state(String target) { return target.equals(id) ? 2 : -1; }
}
final class StandaloneAgentGateway {
    static StandaloneAgentGateway get(Context c) { return new StandaloneAgentGateway(); }
    String directWakeSnapshot(String id) { return id; }
}
final class DirectWakeHttp {
    static int count;
    DirectWakeHttp(Context c) {}
    Runnable send(DirectWake.Request data, String env, String token, String jwt, java.util.function.IntConsumer done) {
        if (!token.equals((data.call == null ? "b" : "a").repeat(64))) throw new AssertionError("token class");
        count++;
        return () -> {};
    }
}
