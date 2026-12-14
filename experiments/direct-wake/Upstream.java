package com.airsim.phonecontrol;
import java.util.UUID;
// Only compiled if the v0.9.10 CloudCallTarget.java path is supplied.
public final class Upstream {
    public static void verify(DirectWake.Request r, UUID old) {
        String id = r.call.toString();
        var target = new CloudCallTarget(id,id,r.generation,id);
        Smoke.check(id.equals(target.resolve(id,id.toUpperCase(java.util.Locale.ROOT),r.generation)),
            "upstream target resolves B");
        Smoke.check(target.resolve(old.toString(),old.toString(),r.generation).isEmpty(),
            "upstream target refuses A");
        Smoke.check(target.resolve(id,id,r.generation+1).isEmpty(),"upstream rejects wrong generation");
    }
}
