package com.aide.mobilestudio.python;

import android.content.Context;

import java.io.File;

/**
 * Shell entry point for Python, launched from wrapper scripts via
 * {@code app_process /system/bin --application … PyToolMain <mode> args…}.
 *
 * Modes:
 *  - {@code python3 <script.py> [args…]}  → run a script (live stdio; also
 *    serves as the interactive REPL when no script is given)
 *  - {@code pip <args…>}                  → the bundled pip (wheel installs)
 *  - {@code python-exec <args…>}          → raw interpreter passthrough
 *
 * Lives on the APK classpath; the wrapper exports CLASSPATH=apk before
 * invoking app_process, the same pattern as NativeBuildToolShim.
 */
public final class PyToolMain {

    private PyToolMain() {}

    public static void main(String[] args) {
        int exit;
        try {
            exit = run(args);
        } catch (Throwable t) {
            System.err.println("PyToolMain: " + t.getClass().getSimpleName()
                    + (t.getMessage() != null ? ": " + t.getMessage() : ""));
            exit = 1;
        }
        System.exit(exit);
    }

    /**
     * Context under app_process: the launched Application instance. AppGlobals
     * / ActivityThread are @hide, so resolve them reflectively.
     */
    private static Context appContext() {
        try {
            Class<?> ag = Class.forName("android.app.AppGlobals");
            Object app = ag.getMethod("getInitialApplication").invoke(null);
            if (app instanceof Context) return (Context) app;
        } catch (Throwable ignored) {}
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Object app = at.getMethod("currentApplication").invoke(null);
            if (app instanceof Context) return (Context) app;
        } catch (Throwable ignored) {}
        return null;
    }

    private static int run(String[] args) throws Exception {
        Context ctx = appContext();
        if (ctx == null) {
            System.err.println("PyToolMain: no application context (wrapper must pass --application)");
            return 1;
        }
        // The wrapper exports MS_PY_MODE; a direct call may pass the mode as
        // the first argument instead.
        String mode = System.getenv("MS_PY_MODE");
        String[] rest = args;
        if (mode == null && args.length > 0
                && ("run".equals(args[0]) || "pip".equals(args[0]) || "python-exec".equals(args[0]))) {
            mode = args[0];
            rest = new String[args.length - 1];
            System.arraycopy(args, 1, rest, 0, rest.length);
        }
        if (mode == null) mode = "run";
        if (args.length == 0 && !"run".equals(mode)) {
            System.err.println("usage: PyToolMain run|pip|python-exec [args…]");
            return 127;
        }

        switch (mode) {
            case "run": {
                // Relative script paths resolve against the caller's cwd.
                if (rest.length > 0 && !rest[0].startsWith("-")) {
                    File script = new File(rest[0]);
                    if (!script.isAbsolute()) {
                        rest[0] = script.getAbsoluteFile().getPath();
                    }
                }
                return live(ctx, rest);
            }
            case "pip": {
                String[] argv = new String[rest.length + 1];
                argv[0] = "-m";
                argv[1] = "pip";
                System.arraycopy(rest, 0, argv, 2, rest.length);
                return live(ctx, argv);
            }
            case "python-exec":
                return live(ctx, rest);
            default:
                // Bare `python3` invocation with the interpreter path mode
                // omitted — treat everything as interpreter args.
                String[] passthrough = new String[args.length];
                System.arraycopy(args, 0, passthrough, 0, args.length);
                return live(ctx, passthrough);
        }
    }

    private static int live(Context ctx, String[] args) throws Exception {
        Process p = PyBridge.spawnLive(ctx, args);
        return p.waitFor();
    }
}
