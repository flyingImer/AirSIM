package com.airsim.phonecontrol;

import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.security.*;
import java.security.spec.ECGenParameterSpec;
import java.security.cert.CertificateFactory;
import java.time.*;
import java.util.UUID;
import javax.net.ssl.*;

public final class Smoke {
    static final String AGENT = "android-123456abcdef123456abcdef";
    static final String BUNDLE = "example.test.two";
    static void check(boolean condition, String name) {
        if (!condition) throw new AssertionError(name);
        System.out.println("OK   " + name);
    }
    static int send(HttpClient client, int port, DirectWake.Request r, String jwt) throws Exception {
        String token = ("voip".equals(r.kind) ? "a" : "b").repeat(64); // synthetic
        var builder = HttpRequest.newBuilder(URI.create("https://127.0.0.1:" + port + "/3/device/" + token))
            .timeout(Duration.ofSeconds(5));
        DirectWake.headers(r, jwt).forEach(builder::header);
        var request = builder.POST(HttpRequest.BodyPublishers.ofString(r.json)).build();
        var res = client.send(request, HttpResponse.BodyHandlers.ofString());
        if (res.version() != HttpClient.Version.HTTP_2) throw new AssertionError("h2");
        if (res.statusCode() == 410 && !res.body().contains("Unregistered"))
            throw new AssertionError("mock response");
        return res.statusCode();
    }
    public static void main(String[] args) throws Exception {
        Path tmp = Path.of(args[0]);
        int port = Integer.parseInt(args[1]);
        KeyStore trust = KeyStore.getInstance("PKCS12"); trust.load(null,null);
        try (var in = Files.newInputStream(tmp.resolve("cert.pem"))) {
            trust.setCertificateEntry("mock",CertificateFactory.getInstance("X.509").generateCertificate(in));
        }
        var factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init(trust);
        SSLContext tls = SSLContext.getInstance("TLS"); tls.init(null,factory.getTrustManagers(),null);
        var client = HttpClient.newBuilder().sslContext(tls).version(HttpClient.Version.HTTP_2)
            .proxy(HttpClient.Builder.NO_PROXY).followRedirects(HttpClient.Redirect.NEVER).build();
        var gen = KeyPairGenerator.getInstance("EC");
        gen.initialize(new ECGenParameterSpec("secp256r1"));
        var pair = gen.generateKeyPair();
        Files.write(tmp.resolve("testpub.der"),pair.getPublic().getEncoded());
        long now = Instant.now().getEpochSecond();
        String jwt = DirectWake.jwt(pair.getPrivate(),"TESTKEY000","TESTTEAM00",now);
        var d = new DirectWake(BUNDLE,AGENT);
        String token = "a".repeat(64);
        check(DirectWake.destination("sandbox",token).equals("https://api.sandbox.push.apple.com/3/device/"+token)
            && DirectWake.destination("production",token).equals("https://api.push.apple.com/3/device/"+token), "pinned APNs hosts");
        try { DirectWake.destination("invalid",token); throw new AssertionError(); }
        catch (IllegalArgumentException expected) { check(true, "no arbitrary endpoint"); }
        check(!DirectWake.validToken(token+"/more") && !DirectWake.validToken("aa"),"strict token path");
        check(DirectWake.acceptsRegistration(AGENT,BUNDLE,"sandbox",5,AGENT,BUNDLE,"sandbox",6,token,token,"1"),"paired revision");
        check(!DirectWake.acceptsRegistration(AGENT,BUNDLE,"sandbox",6,AGENT,BUNDLE,"sandbox",6,token,token,"1"),"registration replay blocked");
        check(!DirectWake.acceptsRegistration(AGENT,BUNDLE,"sandbox",5,AGENT,"wrong","sandbox",6,token,token,"1")
            && !DirectWake.acceptsRegistration(AGENT,BUNDLE,"sandbox",5,AGENT,BUNDLE,"production",6,token,token,"1")
            && !DirectWake.acceptsRegistration(AGENT,BUNDLE,"sandbox",5,"other",BUNDLE,"sandbox",6,token,token,"1"), "peer, topic and environment pinned");
        byte[] secret = new byte[32]; java.util.Arrays.fill(secret,(byte)7);
        String fixture = "CQkJCQkJCQkJCQkJmUAncrW2iUBD5QqgBRnWIadOcOqwjPJqujhMZDMsH0s=";
        check(DirectWakeWire.open(secret,"register",fixture,"test-request").equals("{\"accepted\":\"1\"}"),"CryptoKit registration reply vector");
        String sealed = DirectWakeWire.seal(secret,"register",token,"");
        check(!sealed.contains(token) && token.equals(DirectWakeWire.open(secret,"register",sealed,"")), "encrypted token exchange");
        for(String wrong : new String[]{"resolve","register"}) {
            try { DirectWakeWire.open(secret,wrong,fixture,wrong.equals("resolve")?"test-request":"replay"); throw new AssertionError(); }
            catch (GeneralSecurityException expected) { check(true,"reject swapped request or route"); }
        }
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        check(d.incoming(a,1,now,now,true)==null && d.smsNotice()==null, "unpaired suppresses both");
        d.replaceRegistration(true,true);
        check(d.incoming(a,1,now,now,false)==null, "ended before dispatch");
        check(d.incoming(a,1,now-26,now,true)==null, "queued stale event");
        var ring = d.incoming(a,1,now,now,true);
        check(ring!=null && d.matches(a,a,1,AGENT,a,true,now), "bind live identity before I/O");
        check(d.incoming(a,1,now,now,true)==null, "no duplicate for a repeated ring");
        check(d.incoming(b,1,now,now,true)==null, "second simultaneous call fails closed");
        check(!d.matches(a,a,1,AGENT,a,true,now+25), "expired offer");
        check(!d.matches(a,a,2,AGENT,a,true,now), "wrong generation");
        check(!d.matches(a,b,1,AGENT,a,true,now), "wrong UUID");
        check(!d.matches(a,a,1,"wrong",a,true,now), "wrong paired agent");
        check(!d.matches(a,a,1,AGENT,a,false,now), "no longer ringing");
        check(send(client,port,ring,jwt)==200, "mock HTTP/2 accepted VoIP");
        var notice=d.smsNotice();
        check(send(client,port,notice,jwt)==200, "mock HTTP/2 accepted generic SMS alert");
        d.ended(a,1);
        check(!d.matches(a,a,1,AGENT,a,true,now), "cancellation clears offer");
        var second=d.incoming(b,1,now,now,true);
        check(second!=null && !d.matches(a,a,1,AGENT,b,true,now), "redial B rejects A");
        d.ended(a,1);
        check(d.matches(b,b,1,AGENT,b,true,now),"late end of A leaves B intact");
        if (args.length == 3) {
            Class.forName("com.airsim.phonecontrol.Upstream").getMethod("verify",DirectWake.Request.class,UUID.class)
                .invoke(null,second,a);
        }
        // Inject a synthetic stale-token response using only an ordinary alert, never another VoIP call.
        int status = send(client,port,notice,jwt);
        check(status == 410,"mock HTTP/2 unregistered");
        if(status==410) d.unregistered(notice);
        check(d.smsNotice()==null && d.matches(b,b,1,AGENT,b,true,now),"410 invalidates one token class only");
        d.replaceRegistration(true,true);
        d.unregistered(notice);
        check(d.smsNotice()!=null && !d.matches(b,b,1,AGENT,b,true,now),"late 410 cannot clear new registration");
        d.replaceRegistration(false,false);
        check(d.incoming(a,1,now,now,true)==null && d.smsNotice()==null, "revoked");
    }
}
