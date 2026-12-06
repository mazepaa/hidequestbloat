package dev.hidequestbloat;

import android.app.Application;
import android.content.Context;
import android.content.res.AssetManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Experimental hook for the Environment NUXD scene archive.
 *
 * The upper dome is a separate MeshPlatformComponent in nux_d.hstf/template.
 * When enabled, only dome_c_top_01 is hidden; the skybox and lower dome/floor meshes
 * are deliberately left untouched.
 */
final class NuxdClouds {
    private static final String TAG = "HideQuestBloat/NUXD";
    private static final String PACKAGE = "com.meta.environment.prod.nuxd";
    private static final String SCENE_ASSET = "scene.zip";
    private static final String TEMPLATE =
            "content/meta/nux/nux_d/nux_d.hstf/template";
    private static volatile Context appContext;
    private static volatile byte[] patchedArchive;
    private static volatile boolean installed;

    private NuxdClouds() {}

    static void install(XC_LoadPackage.LoadPackageParam lpparam) {
        synchronized (NuxdClouds.class) {
            if (installed) return;
            installed = true;
        }

        try {
            XposedBridge.hookAllMethods(Application.class, "attach", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        Context base = (Context) param.args[0];
                        appContext = base == null ? null : base.getApplicationContext();
                        LogGate.setContext(base);
                        LogGate.log(TAG + ": Application.attach; cloud toggle="
                                + enabled());
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + ": context capture failed: " + t);
                    }
                }
            });
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": Application.attach hook failed: " + t);
        }

        XC_MethodHook assetHook = new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                try {
                    if (param.args == null || param.args.length == 0
                            || !(param.args[0] instanceof String)) return;
                    String path = (String) param.args[0];
                    if (!isScenePath(path) || !enabled()) return;
                    Object result = param.getResult();
                    if (!(result instanceof InputStream)) return;

                    byte[] replacement = patchedArchive;
                    if (replacement == null) {
                        byte[] original = readAll((InputStream) result);
                        replacement = patchArchive(original);
                        if (replacement == null) {
                            param.setResult(new ByteArrayInputStream(original));
                            LogGate.log(TAG + ": scene.zip found but target entity was not patched");
                            return;
                        }
                        patchedArchive = replacement;
                    } else {
                        try { ((InputStream) result).close(); } catch (Throwable ignored) {}
                    }

                    param.setResult(new ByteArrayInputStream(replacement));
                    LogGate.log(TAG + ": supplied patched scene.zip (" + replacement.length
                            + " bytes) for asset path=" + path);
                } catch (Throwable t) {
                    LogGate.log(TAG + ": asset interception failed: "
                            + t.getClass().getSimpleName() + ": " + t.getMessage());
                }
            }
        };

        try {
            XposedBridge.hookAllMethods(AssetManager.class, "open", assetHook);
            LogGate.log(TAG + ": hooked AssetManager.open");
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": AssetManager.open hook failed: " + t);
        }
        try {
            XposedBridge.hookAllMethods(AssetManager.class, "openNonAsset", assetHook);
            LogGate.log(TAG + ": hooked AssetManager.openNonAsset");
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": AssetManager.openNonAsset hook failed: " + t);
        }
        LogGate.log(TAG + ": installed in " + lpparam.processName);
    }

    private static boolean enabled() {
        Context context = appContext;
        return context != null && Prefs.read(context, Keys.NUXD_HIDE_CLOUDS, 0) == 1;
    }

    private static boolean isScenePath(String path) {
        return SCENE_ASSET.equals(path) || path.endsWith("/" + SCENE_ASSET);
    }

    private static byte[] readAll(InputStream input) throws Exception {
        try (InputStream in = input; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[64 * 1024];
            int n;
            while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
            return out.toByteArray();
        }
    }

    /** Returns null when the expected template/entity is absent or cannot be rewritten. */
    private static byte[] patchArchive(byte[] source) {
        try (ZipInputStream zin = new ZipInputStream(new ByteArrayInputStream(source));
             ByteArrayOutputStream bytes = new ByteArrayOutputStream(source.length);
             ZipOutputStream zout = new ZipOutputStream(bytes)) {
            boolean foundTemplate = false;
            boolean changed = false;
            ZipEntry entry;
            byte[] buffer = new byte[64 * 1024];
            while ((entry = zin.getNextEntry()) != null) {
                ByteArrayOutputStream data = new ByteArrayOutputStream();
                int n;
                while ((n = zin.read(buffer)) != -1) data.write(buffer, 0, n);
                byte[] payload = data.toByteArray();

                if (TEMPLATE.equals(entry.getName())) {
                    foundTemplate = true;
                    payload = hideUpperDome(payload);
                    changed = payload != null;
                    if (!changed) return null;
                }

                ZipEntry copy = new ZipEntry(entry.getName());
                if (entry.getTime() >= 0) copy.setTime(entry.getTime());
                zout.putNextEntry(copy);
                zout.write(payload);
                zout.closeEntry();
                zin.closeEntry();
            }
            zout.finish();
            return foundTemplate && changed ? bytes.toByteArray() : null;
        } catch (Throwable t) {
            LogGate.log(TAG + ": scene archive rewrite failed: " + t);
            return null;
        }
    }

    private static byte[] hideUpperDome(byte[] source) {
        try {
            JSONObject root = new JSONObject(new String(source, StandardCharsets.UTF_8));
            JSONArray entities = root.optJSONArray("entities");
            if (entities == null) return null;
            for (int i = 0; i < entities.length(); i++) {
                JSONObject entity = entities.optJSONObject(i);
                if (entity == null || !"dome_c_top_01".equals(entity.optString("name"))) continue;
                JSONArray components = entity.optJSONArray("components");
                if (components == null) return null;
                for (int j = 0; j < components.length(); j++) {
                    JSONObject component = components.optJSONObject(j);
                    if (component == null) continue;
                    JSONObject wrapper = component.optJSONObject("data");
                    if (wrapper == null || !"horizon::platform_api::MeshPlatformComponent"
                            .equals(wrapper.optString("class"))) continue;
                    JSONObject meshData = wrapper.optJSONObject("data");
                    if (meshData == null) return null;
                    meshData.put("isVisibleSelf", false);
                    LogGate.log(TAG + ": dome_c_top_01 visibility set to false");
                    return root.toString().getBytes(StandardCharsets.UTF_8);
                }
                return null;
            }
            return null;
        } catch (Throwable t) {
            LogGate.log(TAG + ": template JSON patch failed: " + t);
            return null;
        }
    }
}
