package me.hackware.client.compat.xaero;

import net.fabricmc.loader.api.FabricLoader;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Reflection-only bridge to Xaero's Minimap. Loaded lazily so this class is
 * safe to reference even when {@code xaerominimap} is not installed.
 *
 * <p>Touches the following Xaero internals:
 * <ul>
 *   <li>{@code xaero.hud.minimap.BuiltInHudModules#MINIMAP}</li>
 *   <li>{@code xaero.hud.module.HudModule#getCurrentSession()},
 *       {@code getConfirmedTransform()},
 *       {@code setTransform(ModuleTransform)},
 *       {@code confirmTransform()}</li>
 *   <li>{@code xaero.hud.module.ModuleTransform} (public fields
 *       {@code x, y, centered, fromRight, fromBottom, flippedHor, flippedVer})</li>
 *   <li>{@code xaero.hud.minimap.module.MinimapSession#getWidth(double)} /
 *       {@code getHeight(double)}</li>
 * </ul>
 */
public final class XaeroMinimapCompat {

    private static volatile Boolean available;
    private static Object minimapModule;
    private static Method getCurrentSession;
    private static Method getConfirmedTransform;
    private static Method setTransform;
    private static Method confirmTransform;
    private static Method getRenderer;
    private static Method rendererRender;
    private static Method sessionGetWidth;
    private static Method sessionGetHeight;
    private static Method sessionGetConfiguredWidth;
    private static Constructor<?> transformCtor;
    private static Constructor<?> contextCtor;
    private static Field tfX, tfY, tfCentered, tfFromRight, tfFromBottom, tfFlippedH, tfFlippedV;
    private static Field ctxX, ctxY, ctxW, ctxH;

    private XaeroMinimapCompat() {}

    public static boolean isAvailable() {
        Boolean cached = available;
        if (cached != null) return cached;
        synchronized (XaeroMinimapCompat.class) {
            if (available != null) return available;
            available = tryInit();
            return available;
        }
    }

    private static boolean tryInit() {
        if (!FabricLoader.getInstance().isModLoaded("xaerominimap")) return false;
        try {
            Class<?> builtIn = Class.forName("xaero.hud.minimap.BuiltInHudModules");
            minimapModule = builtIn.getField("MINIMAP").get(null);
            if (minimapModule == null) return false;

            Class<?> moduleCls = Class.forName("xaero.hud.module.HudModule");
            getCurrentSession     = moduleCls.getMethod("getCurrentSession");
            getConfirmedTransform = moduleCls.getMethod("getConfirmedTransform");
            confirmTransform      = moduleCls.getMethod("confirmTransform");

            Class<?> transformCls = Class.forName("xaero.hud.module.ModuleTransform");
            setTransform   = moduleCls.getMethod("setTransform", transformCls);
            transformCtor  = transformCls.getDeclaredConstructor();
            tfX            = transformCls.getField("x");
            tfY            = transformCls.getField("y");
            tfCentered     = transformCls.getField("centered");
            tfFromRight    = transformCls.getField("fromRight");
            tfFromBottom   = transformCls.getField("fromBottom");
            tfFlippedH     = transformCls.getField("flippedHor");
            tfFlippedV     = transformCls.getField("flippedVer");

            Class<?> sessionCls = Class.forName("xaero.hud.minimap.module.MinimapSession");
            sessionGetWidth  = sessionCls.getMethod("getWidth",  double.class);
            sessionGetHeight = sessionCls.getMethod("getHeight", double.class);
            try {
                sessionGetConfiguredWidth = sessionCls.getMethod("getConfiguredWidth");
            } catch (NoSuchMethodException ignored) {
                sessionGetConfiguredWidth = null;
            }

            Class<?> rendererCls = Class.forName("xaero.hud.render.module.IModuleRenderer");
            getRenderer = moduleCls.getMethod("getRenderer");
            Class<?> baseSessionCls = Class.forName("xaero.hud.module.ModuleSession");
            Class<?> ctxCls = Class.forName("xaero.hud.render.module.ModuleRenderContext");
            // The render method's third parameter is GuiGraphics under yarn /
            // class_332 under intermediary. Find it by name+arity to be robust.
            rendererRender = null;
            for (Method m : rendererCls.getMethods()) {
                if ("render".equals(m.getName()) && m.getParameterCount() == 4) {
                    rendererRender = m;
                    break;
                }
            }
            if (rendererRender == null) throw new NoSuchMethodException("IModuleRenderer.render");
            contextCtor = ctxCls.getDeclaredConstructor(int.class, int.class, double.class);
            ctxX = ctxCls.getField("x");
            ctxY = ctxCls.getField("y");
            ctxW = ctxCls.getField("w");
            ctxH = ctxCls.getField("h");
            return true;
        } catch (Throwable t) {
            System.err.println("[Hackware/Xaero] reflection init failed: " + t);
            return false;
        }
    }

    /** Current rendered minimap width in screen (gui) pixels, or 0 if unavailable. */
    public static int getMinimapWidth(double guiScale) {
        if (!isAvailable()) return 0;
        try {
            Object session = getCurrentSession.invoke(minimapModule);
            if (session == null) return 0;
            return (int) sessionGetWidth.invoke(session, guiScale);
        } catch (Throwable t) {
            return 0;
        }
    }

    /** Current rendered minimap height in screen (gui) pixels, or 0 if unavailable. */
    public static int getMinimapHeight(double guiScale) {
        if (!isAvailable()) return 0;
        try {
            Object session = getCurrentSession.invoke(minimapModule);
            if (session == null) return 0;
            return (int) sessionGetHeight.invoke(session, guiScale);
        } catch (Throwable t) {
            return 0;
        }
    }

    /**
     * The diameter of the visible map circle/square in vanilla pixels (no
     * frame/info-display padding). Returns 0 when unavailable.
     */
    public static int getMinimapConfiguredWidth() {
        if (!isAvailable() || sessionGetConfiguredWidth == null) return 0;
        try {
            Object session = getCurrentSession.invoke(minimapModule);
            if (session == null) return 0;
            return (int) sessionGetConfiguredWidth.invoke(session);
        } catch (Throwable t) {
            return 0;
        }
    }

    /**
     * Padding (in gui pixels) baked into Xaero's reported minimap width — used
     * for the compass labels (N/S/E/W) drawn outside the actual map circle.
     * Computed from the 18-vanilla-pixel constant Xaero adds in
     * {@code MinimapSession.getConfiguredWidth()}.
     */
    public static int getMinimapMarginGuiPixels(double guiScale) {
        int configured = getMinimapConfiguredWidth();
        int reported = getMinimapWidth(guiScale);
        if (configured <= 0 || reported <= 0) return 0;
        return Math.round(18f * reported / (float) configured);
    }

    /**
     * Render the minimap right now into the supplied graphics at the given
     * gui-pixel rectangle. Used to keep the minimap visible while a screen
     * (e.g. our HUD editor) is open and Xaero's normal HUD render path is
     * paused.
     */
    public static void renderManually(net.minecraft.client.gui.GuiGraphics graphics, float partialTick,
                                      int screenX, int screenY, int width, int height,
                                      int screenW, int screenH, double screenScale) {
        if (!isAvailable() || rendererRender == null || contextCtor == null) {
            logRenderProblem("not-available rendererRender=" + rendererRender + " contextCtor=" + contextCtor);
            return;
        }
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        // Xaero's renderer early-returns when a non-vanilla screen is open
        // (its `hideMinimapUnderScreen` guard). Temporarily clear `mc.screen`
        // for the duration of the call so the renderer proceeds.
        net.minecraft.client.gui.screens.Screen savedScreen = mc.screen;
        try {
            Object session = getCurrentSession.invoke(minimapModule);
            if (session == null) { logRenderProblem("session=null"); return; }
            Object renderer = getRenderer.invoke(minimapModule);
            if (renderer == null) { logRenderProblem("renderer=null"); return; }
            Object ctx = contextCtor.newInstance(screenW, screenH, screenScale);
            ctxX.setInt(ctx, screenX);
            ctxY.setInt(ctx, screenY);
            ctxW.setInt(ctx, width);
            ctxH.setInt(ctx, height);
            mc.screen = null;
            rendererRender.invoke(renderer, session, ctx, graphics, partialTick);
        } catch (Throwable t) {
            logRenderProblem("invoke failed: " + t);
        } finally {
            mc.screen = savedScreen;
        }
    }

    private static boolean renderProblemLogged;
    private static void logRenderProblem(String msg) {
        if (renderProblemLogged) return;
        renderProblemLogged = true;
        System.err.println("[Hackware/Xaero] manual render: " + msg);
    }

    /**
     * Force the minimap to render with its top-left at the given screen pixel
     * coordinates. Preserves any flipping the user configured in Xaero itself.
     */
    public static void setTopLeftPosition(int screenX, int screenY) {
        if (!isAvailable()) return;
        try {
            Object current = getConfirmedTransform.invoke(minimapModule);
            Object t = transformCtor.newInstance();
            tfX.setInt(t, screenX);
            tfY.setInt(t, screenY);
            tfCentered.setBoolean(t, false);
            tfFromRight.setBoolean(t, false);
            tfFromBottom.setBoolean(t, false);
            if (current != null) {
                tfFlippedH.setBoolean(t, tfFlippedH.getBoolean(current));
                tfFlippedV.setBoolean(t, tfFlippedV.getBoolean(current));
            }
            setTransform.invoke(minimapModule, t);
            confirmTransform.invoke(minimapModule);
        } catch (Throwable ignored) {
            // Swallow — Xaero internals can change between versions; degrade gracefully.
        }
    }
}
