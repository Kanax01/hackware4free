package me.hackware.api.util;

import net.fabricmc.loader.api.FabricLoader;

/**
 * Soft-dependency bridge to Iris Shaders.
 * <p>
 * All Iris API class references are confined to inner classes so that the
 * JVM never tries to load them when Iris is absent.  The outer class only
 * checks {@link FabricLoader#isModLoaded} — safe regardless of classpath.
 */
public final class IrisCompat {

    private static final boolean IRIS_LOADED;

    static {
        IRIS_LOADED = FabricLoader.getInstance().isModLoaded("iris");
    }

    private IrisCompat() {}

    /** Returns {@code true} when the Iris mod jar is on the classpath. */
    public static boolean isIrisLoaded() {
        return IRIS_LOADED;
    }

    /**
     * Returns {@code true} when Iris shaders are currently active
     * (compiled and bound).  Always {@code false} when Iris is absent.
     */
    public static boolean areShadersActive() {
        if (!IRIS_LOADED) return false;
        return IrisHolder.areShadersActive();
    }

    /**
     * Returns {@code true} when Iris is currently rendering its shadow pass.
    * Custom render effects should be skipped during shadow rendering.
     */
    public static boolean isRenderingShadowPass() {
        if (!IRIS_LOADED) return false;
        return IrisHolder.isRenderingShadowPass();
    }

    /**
     * Registers a custom {@link com.mojang.blaze3d.pipeline.RenderPipeline}
     * with Iris so it is assigned to the correct gbuffer shader program.
     * No-op when Iris is absent or on API versions before v0.3.
     */
    public static void assignPipeline(
            com.mojang.blaze3d.pipeline.RenderPipeline pipeline,
            Object irisProgram) {
        if (!IRIS_LOADED) return;
        IrisHolder.assignPipeline(pipeline, irisProgram);
    }

    // ── Inner class: only loaded when Iris is present ──────────

    /**
     * Wrapper that actually touches Iris API types.  This class is never
     * loaded by the JVM unless {@link #IRIS_LOADED} is true, so missing
     * classes won't cause {@link NoClassDefFoundError}.
     */
    private static final class IrisHolder {

        static boolean areShadersActive() {
            try {
                return net.irisshaders.iris.api.v0.IrisApi.getInstance()
                        .isShaderPackInUse();
            } catch (Throwable e) {
                return false;
            }
        }

        static boolean isRenderingShadowPass() {
            try {
                return net.irisshaders.iris.api.v0.IrisApi.getInstance()
                        .isRenderingShadowPass();
            } catch (Throwable e) {
                return false;
            }
        }

        static void assignPipeline(
                com.mojang.blaze3d.pipeline.RenderPipeline pipeline,
                Object program) {
            try {
                net.irisshaders.iris.api.v0.IrisApi.getInstance()
                        .assignPipeline(pipeline,
                                (net.irisshaders.iris.api.v0.IrisProgram) program);
            } catch (Throwable ignored) {
                // assignPipeline may not exist on older Iris versions (< v0.3)
            }
        }
    }

    // ── Constants for pipeline assignment (avoids direct enum reference) ──

    /** Returns {@code IrisProgram.ENTITIES} if Iris is loaded, else {@code null}. */
    public static Object programEntities() {
        if (!IRIS_LOADED) return null;
        return IrisProgramHolder.ENTITIES;
    }

    /** Returns {@code IrisProgram.LINES} if Iris is loaded, else {@code null}. */
    public static Object programLines() {
        if (!IRIS_LOADED) return null;
        return IrisProgramHolder.LINES;
    }

    /** Returns {@code IrisProgram.BASIC} if Iris is loaded, else {@code null}. */
    public static Object programBasic() {
        if (!IRIS_LOADED) return null;
        return IrisProgramHolder.BASIC;
    }

    /** Returns {@code IrisProgram.TRANSLUCENT} if Iris is loaded, else {@code null}. */
    public static Object programTranslucent() {
        if (!IRIS_LOADED) return null;
        return IrisProgramHolder.TRANSLUCENT;
    }

    /** Returns {@code IrisProgram.PARTICLES} if Iris is loaded, else {@code null}. */
    public static Object programParticles() {
        if (!IRIS_LOADED) return null;
        return IrisProgramHolder.PARTICLES;
    }

    /** Returns {@code IrisProgram.PARTICLES_TRANSLUCENT} if Iris is loaded, else {@code null}. */
    public static Object programParticlesTranslucent() {
        if (!IRIS_LOADED) return null;
        return IrisProgramHolder.PARTICLES_TRANSLUCENT;
    }

    private static final class IrisProgramHolder {
        static final Object ENTITIES;
        static final Object LINES;
        static final Object BASIC;
        static final Object TRANSLUCENT;
        static final Object PARTICLES;
        static final Object PARTICLES_TRANSLUCENT;
        static {
            Object e = null, l = null, b = null, t = null, p = null, pt = null;
            try {
                e = net.irisshaders.iris.api.v0.IrisProgram.ENTITIES;
                l = net.irisshaders.iris.api.v0.IrisProgram.LINES;
                b = net.irisshaders.iris.api.v0.IrisProgram.BASIC;
                t = net.irisshaders.iris.api.v0.IrisProgram.TRANSLUCENT;
                p = net.irisshaders.iris.api.v0.IrisProgram.PARTICLES;
                pt = net.irisshaders.iris.api.v0.IrisProgram.PARTICLES_TRANSLUCENT;
            } catch (Throwable ignored) {}
            ENTITIES = e;
            LINES = l;
            BASIC = b;
            TRANSLUCENT = t;
            PARTICLES = p;
            PARTICLES_TRANSLUCENT = pt;
        }
    }
}
