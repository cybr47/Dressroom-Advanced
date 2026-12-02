package dev.denver.dressroomadvanced;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.widget.TextView;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/** Correct imported colon geometry at render time, without changing saved view layout. */
final class ColonRenderAlignment {
    private static final Set<Typeface> imported =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    private static final Set<ClassLoader> installed =
            Collections.newSetFromMap(new WeakHashMap<>());
    private static final Map<TextView, Geometry> geometry =
            Collections.synchronizedMap(new WeakHashMap<>());

    private static final class Geometry {
        final Paint measurement = new Paint();
        final Path path = new Path();
        final RectF digits = new RectF(), colon = new RectF();
        boolean ready;
        float offset;

        float offset(Paint paint) {
            if (ready && paint.equalsForTextMeasurement(measurement)) return offset;
            path.rewind();
            paint.getTextPath("0123456789", 0, 10, 0f, 0f, path);
            path.computeBounds(digits, true);
            path.rewind();
            paint.getTextPath(":", 0, 1, 0f, 0f, path);
            path.computeBounds(colon, true);
            float delta = digits.centerY() - colon.centerY();
            offset = !digits.isEmpty() && !colon.isEmpty() && Float.isFinite(delta)
                    && Math.abs(delta) <= digits.height() ? delta : 0f;
            measurement.set(paint);
            ready = true;
            return offset;
        }
    }

    static void markImported(Typeface typeface) {
        imported.add(typeface);
    }

    private static float offset(TextView view) {
        Paint paint = view.getPaint();
        if (!":".contentEquals(view.getText()) || !imported.contains(paint.getTypeface()))
            return 0f;
        return geometry.computeIfAbsent(view, ignored -> new Geometry()).offset(paint);
    }

    static synchronized void install(DressroomModule module, ClassLoader loader) {
        if (loader == null || installed.contains(loader)) return;
        try (HookTransaction hooks = new HookTransaction()) {
            Class<?> glyph = Class.forName(
                    "com.samsung.android.uniform.widget.ClockNonePaddingTextView", false, loader);
            Method draw = glyph.getDeclaredMethod("onDraw", Canvas.class);
            Method blur = glyph.getDeclaredMethod("getPathForBlur");
            if (blur.getReturnType() != Path.class) return;
            hooks.add(module.hook(draw).setId("dressroom-advanced.colon-render-alignment")
                    .intercept(chain -> {
                        float dy = offset((TextView) chain.getThisObject());
                        if (dy == 0f) return chain.proceed();
                        Canvas canvas = (Canvas) chain.getArg(0);
                        int save = canvas.save();
                        try {
                            canvas.translate(0f, dy);
                            return chain.proceed();
                        } finally {
                            canvas.restoreToCount(save);
                        }
                    })::unhook);
            hooks.add(module.hook(blur).setId("dressroom-advanced.colon-blur-alignment")
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        if (!(result instanceof Path path)) return result;
                        float dy = offset((TextView) chain.getThisObject());
                        if (dy == 0f || path.isEmpty()) return result;
                        // Never mutate Samsung's cached outline.
                        Path corrected = new Path(path);
                        corrected.offset(0f, dy);
                        return corrected;
                    })::unhook);
            module.deoptimize(draw);
            module.deoptimize(blur);
            hooks.commit();
            installed.add(loader);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            module.report("Optional imported colon render alignment unavailable", error);
        }
    }

    private ColonRenderAlignment() {}
}
