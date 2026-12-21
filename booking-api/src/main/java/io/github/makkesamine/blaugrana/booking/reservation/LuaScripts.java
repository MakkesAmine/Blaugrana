package io.github.makkesamine.blaugrana.booking.reservation;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;

/** The Lua scripts, each one glued to the shared helpers. Redis runs a script without interruption. */
public final class LuaScripts {

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static RedisScript<List<Object>> load(String resourceDir, String name) {
        String body = read(resourceDir + "/common.lua") + "\n" + read(resourceDir + "/" + name + ".lua");
        DefaultRedisScript script = new DefaultRedisScript<>(body, List.class);
        return script;
    }

    private static String read(String path) {
        try (InputStream in = LuaScripts.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("missing script " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public final RedisScript<List<Object>> reserve;
    public final RedisScript<List<Object>> release;
    public final RedisScript<List<Object>> extend;
    public final RedisScript<List<Object>> sweep;
    public final RedisScript<List<Object>> sold;
    public final RedisScript<List<Object>> unsell;
    public final RedisScript<List<Object>> block;
    public final RedisScript<List<Object>> unblock;

    /** @param resourceDir classpath folder holding the scripts. */
    public LuaScripts(String resourceDir) {
        this(resourceDir, null);
    }

    /** @param reserveBody if not null, replaces reserve.lua (tests use it to inject a bug on purpose). */
    public LuaScripts(String resourceDir, String reserveBody) {
        this.reserve = reserveBody == null
                ? load(resourceDir, "reserve")
                : new DefaultRedisScript<List<Object>>(read(resourceDir + "/common.lua") + "\n" + reserveBody, (Class) List.class);
        this.release = load(resourceDir, "release");
        this.extend = load(resourceDir, "extend");
        this.sweep = load(resourceDir, "sweep");
        this.sold = load(resourceDir, "sold");
        this.unsell = load(resourceDir, "unsell");
        this.block = load(resourceDir, "block");
        this.unblock = load(resourceDir, "unblock");
    }

    public static String reserveSource() {
        return read("/lua/reserve.lua");
    }

    public static LuaScripts standard() {
        return new LuaScripts("/lua");
    }
}
