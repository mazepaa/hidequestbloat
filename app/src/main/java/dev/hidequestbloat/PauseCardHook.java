package dev.hidequestbloat;

import android.view.View;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/** Isolated hook for the System UX pause destination card placeholder. */
final class PauseCardHook {
    private static final String PKG_SYSTEMUX = "com.oculus.systemux";
    private static final int TAG_BG_SAVED = 0x7ffa0208;
    private static final int TAG_BG = 0x7ffa0209;
    private static final int TAG_OVERLAY_SAVED = 0x7ffa020a;
    private static final int TAG_OVERLAY_VISIBILITY = 0x7ffa020b;

    private PauseCardHook() {}

    static void install(ClassLoader classLoader) {
        final String className =
                "com.oculus.panelapp.destinationui.pause.PauseDestinationView";
        try {
            Class<?> pause = Class.forName(className, false, classLoader);
            XposedBridge.hookAllMethods(pause, "A00", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.args == null) return;
                    for (Object arg : param.args) {
                        if (!(arg instanceof View)) continue;
                        final View candidate = (View) arg;
                        Runnable applyCardStyle = () -> {
                            try {
                                boolean transparent =
                                        Prefs.transparentDestinationCard(candidate.getContext());
                                int overlayId = candidate.getResources().getIdentifier(
                                        "background_image_overlay", "id", PKG_SYSTEMUX);
                                if (overlayId != 0) {
                                    View overlay = candidate.findViewById(overlayId);
                                    if (overlay != null) {
                                        if (!Boolean.TRUE.equals(overlay.getTag(TAG_OVERLAY_SAVED))) {
                                            overlay.setTag(TAG_OVERLAY_VISIBILITY,
                                                    overlay.getVisibility());
                                            overlay.setTag(TAG_OVERLAY_SAVED, Boolean.TRUE);
                                        }
                                        if (transparent) {
                                            overlay.setVisibility(View.INVISIBLE);
                                        } else {
                                            Object original = overlay.getTag(TAG_OVERLAY_VISIBILITY);
                                            if (original instanceof Integer) {
                                                overlay.setVisibility((Integer) original);
                                            }
                                        }
                                    }
                                }

                                View current = candidate;
                                for (int i = 0; i < 16 && current != null; i++) {
                                    if (current.getClass().getName().contains("DestinationUIViewBase")) {
                                        if (!Boolean.TRUE.equals(current.getTag(TAG_BG_SAVED))) {
                                            current.setTag(TAG_BG, current.getBackground());
                                            current.setTag(TAG_BG_SAVED, Boolean.TRUE);
                                        }
                                        if (transparent) {
                                            current.setBackground(null);
                                        } else {
                                            current.setBackground((android.graphics.drawable.Drawable)
                                                    current.getTag(TAG_BG));
                                        }
                                        break;
                                    }
                                    if (!(current.getParent() instanceof View)) break;
                                    current = (View) current.getParent();
                                }
                            } catch (Throwable ignored) {
                                // A missing view or changed Horizon implementation is non-fatal.
                            }
                        };
                        if (!candidate.post(applyCardStyle)) applyCardStyle.run();
                    }
                }
            });
            XposedBridge.log("HideQuestBloat: SYSTEMUX_PAUSE_CARD_HOOK_INSTALLED class=" + className);
            LogGate.log("PauseCardHook installed");
        } catch (Throwable t) {
            XposedBridge.log("HideQuestBloat: SYSTEMUX_PAUSE_CARD_HOOK_FAILED "
                    + android.util.Log.getStackTraceString(t));
        }
    }
}
