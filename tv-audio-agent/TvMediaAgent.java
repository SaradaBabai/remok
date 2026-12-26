import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.hardware.input.InputManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.View;
import android.view.WindowManager;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Lightweight ADB shell media agent (`remok-agent.dex`) for Android TVs:
 * - Mode "video <width> <height> <bitrate> <fps>":
 *   Mirrors TV display via SurfaceControl virtual display + H.264 MediaCodec encoder
 *   (tries hardware AVC first, then cleanly falls back to c2.android.avc.encoder / OMX.google.h264.encoder
 *   so TVs like Sony BRAVIA where `/system/bin/screenrecord` crashes still stream smooth 15-30 FPS H.264!).
 * - Mode "audio [micFallback:0|1]":
 *   Tries REMOTE_SUBMIX (internal system playback audio on supported TVs), and optionally TV built-in mic
 *   if internal loopback is locked by TV OS.
 */
public class TvMediaAgent {
    public static void main(String[] args) {
        try {
            Looper.prepareMainLooper();
        } catch (Throwable ignored) {}

        String mode = (args != null && args.length > 0) ? args[0] : "video";
        if ("mouse".equalsIgnoreCase(mode)) {
            runMouseAgent();
        } else if ("audio".equalsIgnoreCase(mode)) {
            boolean allowMicFallback = args.length > 1 && "1".equals(args[1]);
            runAudio(allowMicFallback);
        } else if ("lite".equalsIgnoreCase(mode)) {
            int w = args.length > 1 ? parseInt(args[1], 576) : 576;
            int h = args.length > 2 ? parseInt(args[2], 324) : 324;
            int q = args.length > 3 ? parseInt(args[3], 60) : 60;
            int sleepMs = args.length > 4 ? parseInt(args[4], 45) : 45;
            runLiteJpeg(w, h, q, sleepMs);
        } else {
            int w = args.length > 1 ? parseInt(args[1], 854) : 854;
            int h = args.length > 2 ? parseInt(args[2], 480) : 480;
            int br = args.length > 3 ? parseInt(args[3], 1000000) : 1000000;
            int fps = args.length > 4 ? parseInt(args[4], 20) : 20;
            runVideo(w, h, br, fps);
        }
        System.exit(0);
    }

    private static int parseInt(String s, int def) {
        try { return Integer.parseInt(s); } catch (Exception e) { return def; }
    }

    private static float parseFloat(String s, float def) {
        try { return Float.parseFloat(s); } catch (Exception e) { return def; }
    }

    /**
     * Real-time Magic Remote pointer injector (`mouse` mode):
     * Reads normalized commands from stdin and injects native SOURCE_MOUSE events
     * via InputManager/InputManagerGlobal at up to 60Hz with zero shell-spawn lag.
     *
     * Protocol:
     *   M <nx> <ny>       -> hover move (shows native TV mouse arrow)
     *   C <nx> <ny>       -> left click at cursor
     *   D <nx> <ny>       -> drag down
     *   G <nx> <ny>       -> drag move
     *   U <nx> <ny>       -> drag up
     *   S <nx> <ny> <dy>  -> vertical wheel scroll
     *   K <keycode>       -> key press
     */
    private static void runMouseAgent() {
        final Context ctx = resolveShellContext();
        int[] dispSize = detectDisplaySize(ctx);
        final int srcW = dispSize[0];
        final int srcH = dispSize[1];

        Object resolvedMgr = null;
        Method resolvedMethod = null;
        try {
            Class<?> imgCls = Class.forName("android.hardware.input.InputManagerGlobal");
            resolvedMgr = imgCls.getMethod("getInstance").invoke(null);
            resolvedMethod = imgCls.getMethod("injectInputEvent", InputEvent.class, int.class);
        } catch (Throwable ignored) {}

        if (resolvedMgr == null || resolvedMethod == null) {
            try {
                resolvedMgr = InputManager.class.getMethod("getInstance").invoke(null);
                resolvedMethod = InputManager.class.getMethod("injectInputEvent", InputEvent.class, int.class);
            } catch (Throwable ignored) {}
        }

        if (resolvedMgr == null || resolvedMethod == null) {
            try {
                System.out.write("ERR:InputManager unavailable\n".getBytes("UTF-8"));
                System.out.flush();
            } catch (Exception ignored) {}
            return;
        }

        final Object inputMgr = resolvedMgr;
        final Method injectMethod = resolvedMethod;

        // Detect existing physical/virtual mouse deviceId if present so native hover works even better
        int foundMouseDevId = 0;
        try {
            for (int devId : InputDevice.getDeviceIds()) {
                InputDevice dev = InputDevice.getDevice(devId);
                if (dev != null && dev.supportsSource(InputDevice.SOURCE_MOUSE)) {
                    foundMouseDevId = devId;
                    break;
                }
            }
        } catch (Throwable ignored) {}
        final int mouseDevId = foundMouseDevId;

        final Handler mainHandler = new Handler(Looper.getMainLooper());
        final WindowManager[] wmHolder = new WindowManager[1];
        final View[] cursorViewHolder = new View[1];
        final WindowManager.LayoutParams[] lpHolder = new WindowManager.LayoutParams[1];
        final boolean[] overlayReady = new boolean[1];

        if (ctx != null) {
            try {
                WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
                if (wm != null) {
                    View cursorView = new View(ctx) {
                        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                        private final Paint accentPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                        private final Path arrowPath = new Path();

                        {
                            fillPaint.setColor(Color.WHITE);
                            fillPaint.setStyle(Paint.Style.FILL);
                            strokePaint.setColor(Color.parseColor("#FF101313"));
                            strokePaint.setStyle(Paint.Style.STROKE);
                            strokePaint.setStrokeWidth(3.5f);
                            strokePaint.setStrokeJoin(Paint.Join.ROUND);
                            accentPaint.setColor(Color.parseColor("#FFA9F05D"));
                            accentPaint.setStyle(Paint.Style.FILL);

                            arrowPath.moveTo(4f, 4f);
                            arrowPath.lineTo(4f, 38f);
                            arrowPath.lineTo(13.5f, 29f);
                            arrowPath.lineTo(20f, 42f);
                            arrowPath.lineTo(25.5f, 39.5f);
                            arrowPath.lineTo(19f, 26.5f);
                            arrowPath.lineTo(31f, 26.5f);
                            arrowPath.close();
                        }

                        @Override
                        protected void onDraw(Canvas canvas) {
                            canvas.drawPath(arrowPath, fillPaint);
                            canvas.drawPath(arrowPath, strokePaint);
                            canvas.drawCircle(13f, 20f, 3.2f, accentPaint);
                        }
                    };

                    int[] typesToTry = Build.VERSION.SDK_INT >= 26
                            ? new int[]{WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, 2010, 2006, 2003}
                            : new int[]{2010, 2006, 2003};

                    for (int wType : typesToTry) {
                        try {
                            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                                    48,
                                    48,
                                    wType,
                                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                                    PixelFormat.TRANSLUCENT
                            );
                            lp.gravity = Gravity.TOP | Gravity.LEFT;
                            lp.x = srcW / 2 - 4;
                            lp.y = srcH / 2 - 4;
                            lp.packageName = "com.android.shell";
                            lp.setTitle("RemokMagicCursor");
                            wm.addView(cursorView, lp);
                            wmHolder[0] = wm;
                            cursorViewHolder[0] = cursorView;
                            lpHolder[0] = lp;
                            overlayReady[0] = true;
                            break;
                        } catch (Throwable ignored) {}
                    }
                }
            } catch (Throwable ignored) {}
        }

        try {
            String reply = "OK:" + srcW + ":" + srcH + ":" + (overlayReady[0] ? "1" : "0") + "\n";
            System.out.write(reply.getBytes("UTF-8"));
            System.out.flush();
        } catch (Exception e) {
            return;
        }

        final MotionEvent.PointerProperties[] mouseProps = new MotionEvent.PointerProperties[]{new MotionEvent.PointerProperties()};
        mouseProps[0].id = 0;
        mouseProps[0].toolType = MotionEvent.TOOL_TYPE_MOUSE;

        final MotionEvent.PointerProperties[] touchProps = new MotionEvent.PointerProperties[]{new MotionEvent.PointerProperties()};
        touchProps[0].id = 0;
        touchProps[0].toolType = MotionEvent.TOOL_TYPE_FINGER;

        final MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[]{new MotionEvent.PointerCoords()};

        Thread readerThread = new Thread(() -> {
            long dragDownTime = 0L;
            float curX = srcW * 0.5f;
            float curY = srcH * 0.5f;

            injectMotion(inputMgr, injectMethod, mouseDevId, InputDevice.SOURCE_MOUSE,
                    SystemClock.uptimeMillis(), SystemClock.uptimeMillis(),
                    MotionEvent.ACTION_HOVER_MOVE, curX, curY, 0, 0f, mouseProps, coords);

            try (BufferedReader br = new BufferedReader(new InputStreamReader(System.in, "UTF-8"))) {
                String line;
                while ((line = br.readLine()) != null) {
                    line = line.trim();
                    if (line.isEmpty()) continue;
                    String[] parts = line.split("\\s+");
                    String cmd = parts[0];
                    long now = SystemClock.uptimeMillis();
                    if ("M".equals(cmd) && parts.length >= 3) {
                        curX = Math.max(0f, Math.min(srcW - 1f, parseFloat(parts[1], 0.5f) * srcW));
                        curY = Math.max(0f, Math.min(srcH - 1f, parseFloat(parts[2], 0.5f) * srcH));
                        updateCursorOverlay(mainHandler, wmHolder[0], cursorViewHolder[0], lpHolder[0], (int) curX, (int) curY);
                        injectMotion(inputMgr, injectMethod, mouseDevId, InputDevice.SOURCE_MOUSE,
                                now, now, MotionEvent.ACTION_HOVER_MOVE, curX, curY, 0, 0f, mouseProps, coords);
                    } else if ("C".equals(cmd) && parts.length >= 3) {
                        curX = Math.max(0f, Math.min(srcW - 1f, parseFloat(parts[1], 0.5f) * srcW));
                        curY = Math.max(0f, Math.min(srcH - 1f, parseFloat(parts[2], 0.5f) * srcH));
                        updateCursorOverlay(mainHandler, wmHolder[0], cursorViewHolder[0], lpHolder[0], (int) curX, (int) curY);
                        if (overlayReady[0]) {
                            // Use SOURCE_TOUCHSCREEN for clicks when custom cursor overlay is drawn so TV apps register taps 100%
                            injectMotion(inputMgr, injectMethod, 0, InputDevice.SOURCE_TOUCHSCREEN,
                                    now, now, MotionEvent.ACTION_DOWN, curX, curY, 0, 0f, touchProps, coords);
                            Thread.sleep(28);
                            long upTime = SystemClock.uptimeMillis();
                            injectMotion(inputMgr, injectMethod, 0, InputDevice.SOURCE_TOUCHSCREEN,
                                    now, upTime, MotionEvent.ACTION_UP, curX, curY, 0, 0f, touchProps, coords);
                        } else {
                            // No overlay -> click via SOURCE_MOUSE so Android TV doesn't hide the native pointer
                            injectMotion(inputMgr, injectMethod, mouseDevId, InputDevice.SOURCE_MOUSE,
                                    now, now, MotionEvent.ACTION_DOWN, curX, curY, MotionEvent.BUTTON_PRIMARY, 0f, mouseProps, coords);
                            Thread.sleep(28);
                            long upTime = SystemClock.uptimeMillis();
                            injectMotion(inputMgr, injectMethod, mouseDevId, InputDevice.SOURCE_MOUSE,
                                    now, upTime, MotionEvent.ACTION_UP, curX, curY, 0, 0f, mouseProps, coords);
                            injectMotion(inputMgr, injectMethod, mouseDevId, InputDevice.SOURCE_MOUSE,
                                    upTime, upTime, MotionEvent.ACTION_HOVER_MOVE, curX, curY, 0, 0f, mouseProps, coords);
                        }
                    } else if ("D".equals(cmd) && parts.length >= 3) {
                        curX = Math.max(0f, Math.min(srcW - 1f, parseFloat(parts[1], 0.5f) * srcW));
                        curY = Math.max(0f, Math.min(srcH - 1f, parseFloat(parts[2], 0.5f) * srcH));
                        dragDownTime = now;
                        injectMotion(inputMgr, injectMethod, 0, InputDevice.SOURCE_TOUCHSCREEN,
                                dragDownTime, now, MotionEvent.ACTION_DOWN, curX, curY, 0, 0f, touchProps, coords);
                    } else if ("G".equals(cmd) && parts.length >= 3) {
                        curX = Math.max(0f, Math.min(srcW - 1f, parseFloat(parts[1], 0.5f) * srcW));
                        curY = Math.max(0f, Math.min(srcH - 1f, parseFloat(parts[2], 0.5f) * srcH));
                        updateCursorOverlay(mainHandler, wmHolder[0], cursorViewHolder[0], lpHolder[0], (int) curX, (int) curY);
                        injectMotion(inputMgr, injectMethod, 0, InputDevice.SOURCE_TOUCHSCREEN,
                                dragDownTime > 0 ? dragDownTime : now, now, MotionEvent.ACTION_MOVE, curX, curY, 0, 0f, touchProps, coords);
                    } else if ("U".equals(cmd) && parts.length >= 3) {
                        curX = Math.max(0f, Math.min(srcW - 1f, parseFloat(parts[1], 0.5f) * srcW));
                        curY = Math.max(0f, Math.min(srcH - 1f, parseFloat(parts[2], 0.5f) * srcH));
                        injectMotion(inputMgr, injectMethod, 0, InputDevice.SOURCE_TOUCHSCREEN,
                                dragDownTime > 0 ? dragDownTime : now, now, MotionEvent.ACTION_UP, curX, curY, 0, 0f, touchProps, coords);
                        dragDownTime = 0L;
                    } else if ("S".equals(cmd) && parts.length >= 4) {
                        curX = Math.max(0f, Math.min(srcW - 1f, parseFloat(parts[1], 0.5f) * srcW));
                        curY = Math.max(0f, Math.min(srcH - 1f, parseFloat(parts[2], 0.5f) * srcH));
                        float vScroll = parseFloat(parts[3], 0f);
                        injectMotion(inputMgr, injectMethod, mouseDevId, InputDevice.SOURCE_MOUSE,
                                now, now, MotionEvent.ACTION_SCROLL, curX, curY, 0, vScroll, mouseProps, coords);
                    } else if ("K".equals(cmd) && parts.length >= 2) {
                        int code = parseInt(parts[1], -1);
                        if (code > 0) {
                            KeyEvent down = new KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_DPAD);
                            KeyEvent up = new KeyEvent(now, now + 20, KeyEvent.ACTION_UP, code, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_DPAD);
                            injectMethod.invoke(inputMgr, down, 0);
                            injectMethod.invoke(inputMgr, up, 0);
                        }
                    } else if ("Q".equals(cmd)) {
                        break;
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                mainHandler.post(() -> {
                    if (wmHolder[0] != null && cursorViewHolder[0] != null) {
                        try { wmHolder[0].removeViewImmediate(cursorViewHolder[0]); } catch (Throwable ignored) {}
                    }
                    try { Looper.getMainLooper().quitSafely(); } catch (Throwable ignored) {}
                });
            }
        }, "remok-mouse-reader");
        readerThread.start();

        Looper.loop();
    }

    private static void updateCursorOverlay(
            Handler handler,
            WindowManager wm,
            View cursorView,
            WindowManager.LayoutParams lp,
            int x,
            int y
    ) {
        if (wm == null || cursorView == null || lp == null) return;
        handler.post(() -> {
            try {
                lp.x = x - 4;
                lp.y = y - 4;
                wm.updateViewLayout(cursorView, lp);
            } catch (Throwable ignored) {}
        });
    }

    private static void injectMotion(
            Object inputMgr,
            Method injectMethod,
            int deviceId,
            int source,
            long downTime,
            long eventTime,
            int action,
            float x,
            float y,
            int buttonState,
            float vScroll,
            MotionEvent.PointerProperties[] props,
            MotionEvent.PointerCoords[] coords
    ) {
        try {
            coords[0].clear();
            coords[0].x = x;
            coords[0].y = y;
            coords[0].pressure = (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) ? 1.0f : 0.0f;
            coords[0].size = 1.0f;
            if (action == MotionEvent.ACTION_SCROLL) {
                coords[0].setAxisValue(MotionEvent.AXIS_VSCROLL, vScroll);
            }
            MotionEvent ev = MotionEvent.obtain(
                    downTime,
                    eventTime,
                    action,
                    1,
                    props,
                    coords,
                    0,
                    buttonState,
                    1.0f,
                    1.0f,
                    deviceId,
                    0,
                    source,
                    0
            );
            injectMethod.invoke(inputMgr, ev, 0);
            ev.recycle();
        } catch (Throwable ignored) {}
    }

    private static Context resolveShellContext() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Object thread = at.getMethod("systemMain").invoke(null);
            Context sysCtx = (Context) at.getMethod("getSystemContext").invoke(thread);
            try {
                Context shellCtx = sysCtx.createPackageContext(
                        "com.android.shell",
                        Context.CONTEXT_IGNORE_SECURITY | Context.CONTEXT_INCLUDE_CODE
                );
                if (shellCtx != null) return shellCtx;
            } catch (Throwable ignored) {}
            return new ContextWrapper(sysCtx) {
                @Override public String getPackageName() { return "com.android.shell"; }
                @Override public String getOpPackageName() { return "com.android.shell"; }
            };
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int[] detectDisplaySize(Context ctx) {
        int dw = 1920;
        int dh = 1080;
        try {
            if (ctx != null) {
                DisplayManager dm = (DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE);
                Display d = dm != null ? dm.getDisplay(Display.DEFAULT_DISPLAY) : null;
                if (d != null) {
                    DisplayMetrics metrics = new DisplayMetrics();
                    d.getRealMetrics(metrics);
                    if (metrics.widthPixels > 0 && metrics.heightPixels > 0) {
                        dw = metrics.widthPixels;
                        dh = metrics.heightPixels;
                    }
                }
            }
        } catch (Throwable ignored) {}
        return new int[]{dw, dh};
    }

    private static void runLiteJpeg(int reqW, int reqH, int jpegQuality, int sleepMs) {
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
        } catch (Throwable ignored) {}

        Context ctx = resolveShellContext();
        int[] dispSize = detectDisplaySize(ctx);
        int srcW = dispSize[0];
        int srcH = dispSize[1];
        int outW = Math.max(320, Math.min(1280, (reqW / 2) * 2));
        int outH = Math.max(180, (((outW * srcH) / srcW) / 2) * 2);
        int quality = Math.max(30, Math.min(85, jpegQuality));
        int interval = Math.max(20, Math.min(250, sleepMs));

        try {
            Class<?> sc = Class.forName("android.view.SurfaceControl");
            IBinder token = null;
            try {
                long[] ids = (long[]) sc.getMethod("getPhysicalDisplayIds").invoke(null);
                if (ids != null && ids.length > 0) {
                    token = (IBinder) sc.getMethod("getPhysicalDisplayToken", long.class).invoke(null, ids[0]);
                }
            } catch (Throwable ignored) {}
            if (token == null) {
                try {
                    token = (IBinder) sc.getMethod("getInternalDisplayToken").invoke(null);
                } catch (Throwable ignored) {}
            }

            Constructor<?> bCtor = null;
            Method bSetSize = null;
            Method bBuild = null;
            Method capDisplay = null;
            if (token != null) {
                try {
                    Class<?> bCls = Class.forName("android.view.SurfaceControl$DisplayCaptureArgs$Builder");
                    Class<?> dcaCls = Class.forName("android.view.SurfaceControl$DisplayCaptureArgs");
                    bCtor = bCls.getConstructor(IBinder.class);
                    bSetSize = bCls.getMethod("setSize", int.class, int.class);
                    bBuild = bCls.getMethod("build");
                    capDisplay = sc.getMethod("captureDisplay", dcaCls);
                } catch (Throwable ignored) {
                    capDisplay = null;
                }
            }

            Method legacyScreenshot = null;
            if (capDisplay == null) {
                try {
                    legacyScreenshot = sc.getMethod("screenshot", Rect.class, int.class, int.class, int.class);
                } catch (Throwable ignored) {}
            }

            if (capDisplay == null && legacyScreenshot == null) {
                System.out.write("ERR:captureDisplay unavailable\n".getBytes("UTF-8"));
                System.out.flush();
                return;
            }

            final OutputStream out = System.out;
            ByteBuffer hdr = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN);
            hdr.put((byte) 'R').put((byte) 'M').put((byte) 'K').put((byte) 'J');
            hdr.putInt(outW);
            hdr.putInt(outH);
            hdr.putInt(srcW);
            hdr.putInt(srcH);
            out.write(hdr.array());
            out.flush();

            final ArrayBlockingQueue<Bitmap> frameQueue = new ArrayBlockingQueue<>(2);
            final boolean[] running = {true};
            final Throwable[] encError = {null};

            Thread encThread = new Thread(() -> {
                try {
                    Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
                } catch (Throwable ignored) {}
                ByteArrayOutputStream baos = new ByteArrayOutputStream(49152);
                ByteBuffer lenBuf = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
                while (running[0] || !frameQueue.isEmpty()) {
                    try {
                        Bitmap b = frameQueue.poll(30, TimeUnit.MILLISECONDS);
                        if (b == null) continue;
                        baos.reset();
                        b.compress(Bitmap.CompressFormat.JPEG, quality, baos);
                        b.recycle();
                        byte[] jpeg = baos.toByteArray();
                        if (jpeg.length > 0) {
                            lenBuf.clear();
                            lenBuf.putInt(jpeg.length);
                            out.write(lenBuf.array());
                            out.write(jpeg);
                            out.flush();
                        }
                    } catch (Throwable t) {
                        encError[0] = t;
                        running[0] = false;
                        break;
                    }
                }
            }, "remok-lite-enc");
            encThread.start();

            try {
                while (running[0] && encError[0] == null) {
                    Bitmap hwBmp = null;
                    Object shb = null;
                    try {
                        if (capDisplay != null) {
                            Object b = bCtor.newInstance(token);
                            bSetSize.invoke(b, outW, outH);
                            Object dca = bBuild.invoke(b);
                            shb = capDisplay.invoke(null, dca);
                            if (shb != null) {
                                hwBmp = (Bitmap) shb.getClass().getMethod("asBitmap").invoke(shb);
                            }
                        } else if (legacyScreenshot != null) {
                            hwBmp = (Bitmap) legacyScreenshot.invoke(null, new Rect(0, 0, srcW, srcH), outW, outH, 0);
                        }

                        if (hwBmp != null) {
                            Bitmap swBmp = (Build.VERSION.SDK_INT >= 26 && hwBmp.getConfig() == Bitmap.Config.HARDWARE)
                                    ? hwBmp.copy(Bitmap.Config.ARGB_8888, false)
                                    : hwBmp;
                            if (swBmp != hwBmp) hwBmp.recycle();
                            hwBmp = null;
                            if (!frameQueue.offer(swBmp)) {
                                Bitmap dropped = frameQueue.poll();
                                if (dropped != null) dropped.recycle();
                                if (!frameQueue.offer(swBmp)) swBmp.recycle();
                            }
                        }
                    } finally {
                        if (hwBmp != null) {
                            try { hwBmp.recycle(); } catch (Throwable ignored) {}
                        }
                        if (shb != null) {
                            try { shb.getClass().getMethod("close").invoke(shb); } catch (Throwable ignored) {}
                        }
                    }
                    if (interval > 0) Thread.sleep(interval);
                }
            } finally {
                running[0] = false;
                try { encThread.join(500); } catch (Throwable ignored) {}
                Bitmap rem;
                while ((rem = frameQueue.poll()) != null) {
                    try { rem.recycle(); } catch (Throwable ignored) {}
                }
            }
        } catch (Throwable t) {
            try {
                System.out.write(("ERR:" + t.getMessage() + "\n").getBytes("UTF-8"));
                System.out.flush();
            } catch (Exception ignored) {}
        }
    }

    private static void runVideo(int reqW, int reqH, int bitrate, int fps) {
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
        } catch (Throwable ignored) {}
        Context ctx = resolveShellContext();
        int[] dispSize = detectDisplaySize(ctx);
        int srcW = dispSize[0];
        int srcH = dispSize[1];
        // Keep aspect ratio & align to multiples of 16 for MediaCodec
        int outW = Math.max(320, (reqW / 16) * 16);
        int outH = Math.max(180, (((outW * srcH) / srcW) / 16) * 16);

        IBinder display = null;
        MediaCodec codec = null;
        Surface surface = null;

        try {
            Class<?> sc = Class.forName("android.view.SurfaceControl");
            display = (IBinder) sc.getMethod("createDisplay", String.class, boolean.class)
                    .invoke(null, "remok-live", false);

            List<String> encoderNames = new ArrayList<>();
            MediaCodecList mcl = new MediaCodecList(MediaCodecList.ALL_CODECS);
            for (MediaCodecInfo info : mcl.getCodecInfos()) {
                if (!info.isEncoder()) continue;
                for (String t : info.getSupportedTypes()) {
                    if ("video/avc".equalsIgnoreCase(t)) {
                        encoderNames.add(info.getName());
                        break;
                    }
                }
            }
            // Prefer c2.android.avc.encoder / software or working hardware encoder cleanly
            encoderNames.sort((a, b) -> {
                boolean aSw = a.startsWith("c2.android") || a.startsWith("OMX.google");
                boolean bSw = b.startsWith("c2.android") || b.startsWith("OMX.google");
                return Boolean.compare(aSw, bSw); // try hardware first, fallback to software
            });

            for (String encName : encoderNames) {
                boolean isSw = encName.startsWith("c2.android") || encName.startsWith("OMX.google");
                MediaCodec candidate = null;
                try {
                    candidate = MediaCodec.createByCodecName(encName);
                    MediaFormat mf = MediaFormat.createVideoFormat("video/avc", outW, outH);
                    mf.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
                    mf.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
                    mf.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
                    mf.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
                    if (!isSw) {
                        // Hardware encoders like OMX.MTK reject KEY_MAX_B_FRAMES / KEY_LOW_LATENCY; Baseline+Level3.1 starts cleanly
                        mf.setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline);
                        mf.setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel31);
                    } else {
                        mf.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 80000L);
                        if (Build.VERSION.SDK_INT >= 29) {
                            mf.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0);
                        }
                    }
                    candidate.configure(mf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                    surface = candidate.createInputSurface();
                    candidate.start();
                    codec = candidate;
                    break;
                } catch (Throwable ignored) {
                    if (candidate != null) {
                        try { candidate.release(); } catch (Exception ignored2) {}
                    }
                    surface = null;
                }
            }

            if (codec == null || surface == null) {
                System.out.write("ERR:No working H264 encoder\n".getBytes("UTF-8"));
                System.out.flush();
                return;
            }

            sc.getMethod("openTransaction").invoke(null);
            try {
                sc.getMethod("setDisplaySurface", IBinder.class, Surface.class).invoke(null, display, surface);
                sc.getMethod("setDisplayProjection", IBinder.class, int.class, Rect.class, Rect.class)
                        .invoke(null, display, 0, new Rect(0, 0, srcW, srcH), new Rect(0, 0, outW, outH));
                sc.getMethod("setDisplayLayerStack", IBinder.class, int.class).invoke(null, display, 0);
            } finally {
                sc.getMethod("closeTransaction").invoke(null);
            }

            // Header: RMK2 + outW + outH + srcW + srcH (20 bytes)
            OutputStream out = System.out;
            ByteBuffer hdr = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN);
            hdr.put((byte) 'R').put((byte) 'M').put((byte) 'K').put((byte) '2');
            hdr.putInt(outW);
            hdr.putInt(outH);
            hdr.putInt(srcW);
            hdr.putInt(srcH);
            out.write(hdr.array());
            out.flush();

            MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
            byte[] xfer = new byte[262144];
            while (true) {
                int idx = codec.dequeueOutputBuffer(bi, 16000L);
                if (idx >= 0) {
                    ByteBuffer buf = codec.getOutputBuffer(idx);
                    if (buf != null && bi.size > 0) {
                        buf.position(bi.offset);
                        buf.limit(bi.offset + bi.size);
                        int rem = bi.size;
                        while (rem > 0) {
                            int n = Math.min(rem, xfer.length);
                            buf.get(xfer, 0, n);
                            out.write(xfer, 0, n);
                            rem -= n;
                        }
                        out.flush();
                    }
                    codec.releaseOutputBuffer(idx, false);
                    if ((bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                }
            }
        } catch (Throwable t) {
            try {
                System.out.write(("ERR:" + t.getMessage() + "\n").getBytes("UTF-8"));
                System.out.flush();
            } catch (Exception ignored) {}
        } finally {
            if (codec != null) {
                try { codec.stop(); } catch (Exception ignored) {}
                try { codec.release(); } catch (Exception ignored) {}
            }
            if (surface != null) {
                try { surface.release(); } catch (Exception ignored) {}
            }
            if (display != null) {
                try {
                    Class.forName("android.view.SurfaceControl")
                            .getMethod("destroyDisplay", IBinder.class).invoke(null, display);
                } catch (Exception ignored) {}
            }
        }
    }

    private static void runAudio(boolean allowMicFallback) {
        Context shellCtx = resolveShellContext();
        int[] sources = allowMicFallback
                ? new int[]{MediaRecorder.AudioSource.REMOTE_SUBMIX, MediaRecorder.AudioSource.CAMCORDER, MediaRecorder.AudioSource.MIC}
                : new int[]{MediaRecorder.AudioSource.REMOTE_SUBMIX};
        int[][] configs = {
                {48000, AudioFormat.CHANNEL_IN_STEREO, 2},
                {48000, AudioFormat.CHANNEL_IN_MONO, 1},
                {44100, AudioFormat.CHANNEL_IN_STEREO, 2},
                {44100, AudioFormat.CHANNEL_IN_MONO, 1}
        };

        AudioRecord rec = null;
        int chosenRate = 48000;
        int chosenCh = 2;
        byte modeTag = 'S'; // 'S' = internal submix, 'M' = TV room mic

        outer:
        for (int src : sources) {
            for (int[] cfg : configs) {
                int rate = cfg[0];
                int chMask = cfg[1];
                int chCount = cfg[2];
                try {
                    int minBuf = AudioRecord.getMinBufferSize(rate, chMask, AudioFormat.ENCODING_PCM_16BIT);
                    if (minBuf <= 0) continue;
                    int bufSize = Math.max(minBuf * 2, rate * chCount * 2 / 10);
                    AudioRecord.Builder b = new AudioRecord.Builder()
                            .setAudioSource(src)
                            .setAudioFormat(new AudioFormat.Builder()
                                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                    .setSampleRate(rate)
                                    .setChannelMask(chMask)
                                    .build())
                            .setBufferSizeInBytes(bufSize);
                    if (shellCtx != null && Build.VERSION.SDK_INT >= 31) {
                        b.setContext(shellCtx);
                    }
                    AudioRecord candidate = b.build();
                    if (candidate.getState() == AudioRecord.STATE_INITIALIZED) {
                        rec = candidate;
                        chosenRate = rate;
                        chosenCh = chCount;
                        modeTag = (src == MediaRecorder.AudioSource.REMOTE_SUBMIX) ? (byte) 'S' : (byte) 'M';
                        break outer;
                    }
                    candidate.release();
                } catch (Throwable ignored) {}
            }
        }

        if (rec == null) {
            try {
                System.out.write("ERR:TV OS blocks system audio capture (REMOTE_SUBMIX unavailable)\n".getBytes("UTF-8"));
                System.out.flush();
            } catch (Exception ignored) {}
            return;
        }

        try {
            int outRate = chosenRate / 2;
            OutputStream out = System.out;
            ByteBuffer hdr = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
            hdr.put((byte) 'R').put((byte) 'M').put((byte) 'K').put(modeTag);
            hdr.putInt(outRate);
            out.write(hdr.array());
            out.flush();

            rec.startRecording();
            int inSamplesPerFrame = chosenRate / 50;
            int inBytesLen = inSamplesPerFrame * chosenCh * 2;
            byte[] inBuf = new byte[inBytesLen];
            byte[] outBuf = new byte[(inSamplesPerFrame / 2) * 2];

            while (true) {
                int n = rec.read(inBuf, 0, inBuf.length);
                if (n <= 0) {
                    if (n < 0) break;
                    continue;
                }
                int outIdx = 0;
                if (chosenCh == 2) {
                    for (int i = 0; i + 7 < n && outIdx + 1 < outBuf.length; i += 8) {
                        int l0 = (short) ((inBuf[i] & 0xFF) | (inBuf[i + 1] << 8));
                        int r0 = (short) ((inBuf[i + 2] & 0xFF) | (inBuf[i + 3] << 8));
                        int l1 = (short) ((inBuf[i + 4] & 0xFF) | (inBuf[i + 5] << 8));
                        int r1 = (short) ((inBuf[i + 6] & 0xFF) | (inBuf[i + 7] << 8));
                        int mixed = (l0 + r0 + l1 + r1) >> 2;
                        outBuf[outIdx++] = (byte) (mixed & 0xFF);
                        outBuf[outIdx++] = (byte) ((mixed >> 8) & 0xFF);
                    }
                } else {
                    for (int i = 0; i + 3 < n && outIdx + 1 < outBuf.length; i += 4) {
                        int s0 = (short) ((inBuf[i] & 0xFF) | (inBuf[i + 1] << 8));
                        int s1 = (short) ((inBuf[i + 2] & 0xFF) | (inBuf[i + 3] << 8));
                        int mixed = (s0 + s1) >> 1;
                        outBuf[outIdx++] = (byte) (mixed & 0xFF);
                        outBuf[outIdx++] = (byte) ((mixed >> 8) & 0xFF);
                    }
                }
                if (outIdx > 0) {
                    out.write(outBuf, 0, outIdx);
                    out.flush();
                }
            }
        } catch (Throwable ignored) {
        } finally {
            try { rec.stop(); } catch (Exception ignored) {}
            try { rec.release(); } catch (Exception ignored) {}
        }
    }
}
