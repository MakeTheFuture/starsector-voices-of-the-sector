package com.makethefuture.voicesofthesector;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Reflection-free helper built on java.lang.invoke.MethodHandles.
 *
 * Starsector's ScriptClassLoader blocks java.lang.reflect.* for mod classes.
 * MethodHandles are permitted and allow safe runtime interop with TextPanelAPI
 * children and optional LunaLib settings.
 */
final class SafeInvoke {

    private SafeInvoke() {
    }

    static MethodHandle virtual(Class<?> owner, String name, Class<?> returnType, Class<?>... params) {
        try {
            return MethodHandles.publicLookup().findVirtual(owner, name, MethodType.methodType(returnType, params));
        } catch (Throwable t) {
            return null;
        }
    }

    static MethodHandle statik(Class<?> owner, String name, Class<?> returnType, Class<?>... params) {
        try {
            return MethodHandles.publicLookup().findStatic(owner, name, MethodType.methodType(returnType, params));
        } catch (Throwable t) {
            return null;
        }
    }

    /** A public static field (for example a Kotlin "Companion"), read as a handle that takes no arguments. */
    static MethodHandle staticGetter(Class<?> owner, String field, Class<?> type) {
        try {
            return MethodHandles.publicLookup().findStaticGetter(owner, field, type);
        } catch (Throwable t) {
            return null;
        }
    }

    static Class<?> classOrNull(String name) {
        try {
            return Class.forName(name);
        } catch (Throwable t) {
            return null;
        }
    }

    static Object call(MethodHandle handle, Object... args) {
        if (handle == null) {
            return null;
        }
        try {
            return handle.invokeWithArguments(args);
        } catch (Throwable t) {
            return null;
        }
    }

    static MethodHandle staticStringString(Class<?> owner, String name, Class<?>... returnTypeCandidates) {
        for (Class<?> rt : returnTypeCandidates) {
            MethodHandle h = statik(owner, name, rt, String.class, String.class);
            if (h != null) {
                return h;
            }
        }
        return null;
    }
}
