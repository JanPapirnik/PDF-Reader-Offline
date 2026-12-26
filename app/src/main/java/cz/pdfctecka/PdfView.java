package cz.pdfctecka;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.pdf.PdfRenderer;
import android.util.LruCache;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.OverScroller;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;

/**
 * Stránky pod sebou s posunem a zoomem. Každá stránka má náhled v šířce displeje;
 * při přiblížení se po ustálení dokreslí ostrý výřez obrazovky (sharp).
 */
final class PdfView extends View {
    interface PageListener { void onPage(int page, int count); }

    private static final float MAX_ZOOM = 6f;
    private static final int MAX_PIXELS = 4_000_000;

    private final ExecutorService worker;
    private final PageListener listener;
    private final GestureDetector gestures;
    private final ScaleGestureDetector scaler;
    private final OverScroller scroller;
    private final Paint white = new Paint();
    private final Paint smooth = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint paper = new Paint();

    /** Obrátí světlost a zachová odstín: bílá -> #121212, černá -> #E0E0E0. */
    private static final ColorMatrixColorFilter NIGHT = nightFilter();
    private final RectF dst = new RectF();
    private final Set<Integer> pending = new HashSet<>();
    private final LruCache<Integer, Bitmap> cache =
            new LruCache<Integer, Bitmap>((int) (Runtime.getRuntime().maxMemory() / 4)) {
                @Override protected int sizeOf(Integer k, Bitmap b) { return b.getByteCount(); }
            };

    private PdfRenderer renderer;
    private float[] ratios = new float[0];
    private float[] tops = new float[1]; // vršky stránek při zoomu 1; poslední = výška celku
    private final float gap;
    private float zoom = 1, x, y;        // posun v pixelech obrazovky
    private int page = -1, startPage;
    private volatile int firstVisible, lastVisible;
    private volatile int generation;     // zneplatní rozpracované vykreslování

    private Bitmap sharp;
    private float sharpZoom, sharpX, sharpY;
    private volatile int sharpRequest;
    private final Runnable sharpen = this::requestSharp;

    PdfView(Context c, ExecutorService worker, PageListener listener) {
        super(c);
        this.worker = worker;
        this.listener = listener;
        gap = 8 * getResources().getDisplayMetrics().density;
        white.setColor(0xFFFFFFFF);
        setNight(false);
        scroller = new OverScroller(c);
        scaler = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector d) {
                zoomTo(zoom * d.getScaleFactor(), d.getFocusX(), d.getFocusY());
                return true;
            }
        });
        gestures = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) {
                scroller.forceFinished(true);
                return true;
            }
            @Override public boolean onScroll(MotionEvent a, MotionEvent b, float dx, float dy) {
                x += dx;
                y += dy;
                changed();
                return true;
            }
            @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                scroller.fling((int) x, (int) y, (int) -vx, (int) -vy, 0, (int) maxX(), 0, (int) maxY());
                postInvalidateOnAnimation();
                return true;
            }
            @Override public boolean onDoubleTap(MotionEvent e) {
                zoomTo(zoom > 1.1f ? 1 : 2.5f, e.getX(), e.getY());
                return true;
            }
        });
    }

    void setDocument(PdfRenderer r, float[] pageRatios, int start) {
        renderer = r;
        ratios = pageRatios;
        startPage = Math.min(start, Math.max(0, ratios.length - 1));
        if (getWidth() > 0) {
            layoutPages();
            goTo(startPage);
        }
    }

    void release() {
        generation++;
        renderer = null;
        removeCallbacks(sharpen);
    }

    private static ColorMatrixColorFilter nightFilter() {
        float s = (224 - 18) / 255f;
        float r = -2 * 0.2126f * s, g = -2 * 0.7152f * s, b = -2 * 0.0722f * s;
        return new ColorMatrixColorFilter(new float[]{
                r + s, g, b, 0, 224,
                r, g + s, b, 0, 224,
                r, g, b + s, 0, 224,
                0, 0, 0, 1, 0});
    }

    void setNight(boolean night) {
        smooth.setColorFilter(night ? NIGHT : null);
        paper.setColor(night ? 0xFF121212 : 0xFFFFFFFF);
        setBackgroundColor(night ? 0xFF2C2C2C : 0xFF616161);
        invalidate();
    }

    int pageCount() { return ratios.length; }

    int currentPage() { return Math.max(0, page < 0 ? startPage : page); }

    void goTo(int p) {
        scroller.forceFinished(true);
        y = tops[p] * zoom;
        changed();
    }

    private void layoutPages() {
        tops = new float[ratios.length + 1];
        for (int i = 0; i < ratios.length; i++) tops[i + 1] = tops[i] + ratios[i] * getWidth() + gap;
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        if (renderer == null || w == 0 || h == 0) return;
        if (w == ow) {
            changed();
            return;
        }
        // Po otočení zůstat na stejném místě dokumentu.
        int p = currentPage();
        float inPage = 0;
        if (ow > 0 && ratios.length > 0) {
            inPage = (y / zoom - tops[p]) / (tops[p + 1] - tops[p]);
            x = x * w / ow;
        }
        generation++;
        pending.clear();
        cache.evictAll();
        sharp = null;
        layoutPages();
        y = (tops[p] + inPage * (tops[p + 1] - tops[p])) * zoom;
        changed();
    }

    private float maxX() { return Math.max(0, getWidth() * (zoom - 1)); }

    private float maxY() { return Math.max(0, tops[tops.length - 1] * zoom - getHeight()); }

    private void zoomTo(float z, float fx, float fy) {
        z = Math.max(1, Math.min(MAX_ZOOM, z));
        x = (x + fx) * z / zoom - fx;
        y = (y + fy) * z / zoom - fy;
        zoom = z;
        changed();
    }

    private int pageAt(float worldY) {
        int lo = 0, hi = ratios.length - 1;
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (tops[mid] <= worldY) lo = mid; else hi = mid - 1;
        }
        return lo;
    }

    private void changed() {
        if (ratios.length == 0) return;
        x = Math.max(0, Math.min(maxX(), x));
        y = Math.max(0, Math.min(maxY(), y));
        firstVisible = pageAt(y / zoom);
        lastVisible = pageAt((y + getHeight()) / zoom);
        // Aktuální je stránka ve třetině obrazovky; na konci dokumentu poslední.
        int p = maxY() > 0 && y >= maxY() - 1 ? ratios.length - 1 : pageAt((y + getHeight() / 3f) / zoom);
        if (p != page) {
            page = p;
            listener.onPage(p, ratios.length);
        }
        sharpRequest++;
        removeCallbacks(sharpen);
        if (zoom > 1.01f) postDelayed(sharpen, 150); else sharp = null;
        invalidate();
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (renderer == null) return false;
        scaler.onTouchEvent(e);
        gestures.onTouchEvent(e);
        return true;
    }

    @Override public void computeScroll() {
        if (scroller.computeScrollOffset()) {
            x = scroller.getCurrX();
            y = scroller.getCurrY();
            changed();
        }
    }

    @Override protected void onDraw(Canvas c) {
        if (renderer == null || ratios.length == 0) return;
        for (int i = firstVisible; i <= lastVisible; i++) {
            float top = tops[i] * zoom - y;
            dst.set(-x, top, getWidth() * zoom - x, top + ratios[i] * getWidth() * zoom);
            c.drawRect(dst, paper);
            Bitmap b = cache.get(i);
            if (b != null) c.drawBitmap(b, null, dst, smooth); else requestPage(i);
        }
        if (lastVisible + 1 < ratios.length && cache.get(lastVisible + 1) == null) requestPage(lastVisible + 1);
        if (sharp != null) {
            float k = zoom / sharpZoom;
            float l = sharpX * k - x, t = sharpY * k - y;
            dst.set(l, t, l + sharp.getWidth() * k, t + sharp.getHeight() * k);
            c.drawBitmap(sharp, null, dst, smooth);
        }
    }

    private void requestPage(int i) {
        if (!pending.add(i)) return;
        PdfRenderer r = renderer;
        int gen = generation, w = getWidth();
        float ratio = ratios[i];
        worker.execute(() -> {
            if (gen != generation) return;
            Bitmap b = null;
            if (i >= firstVisible - 1 && i <= lastVisible + 1) {
                float s = (float) Math.min(1, Math.sqrt(MAX_PIXELS / ((double) w * w * ratio)));
                b = Bitmap.createBitmap(Math.max(1, (int) (w * s)), Math.max(1, (int) (w * s * ratio)),
                        Bitmap.Config.ARGB_8888);
                b.eraseColor(0xFFFFFFFF);
                try (PdfRenderer.Page p = r.openPage(i)) {
                    p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                } catch (RuntimeException ignored) {
                    // Vadná stránka zůstane bílá, zbytek dokumentu jde číst.
                }
            }
            Bitmap done = b;
            post(() -> {
                if (gen != generation) return;
                pending.remove(i);
                if (done != null) cache.put(i, done);
                invalidate();
            });
        });
    }

    private void requestSharp() {
        if (renderer == null || getWidth() == 0 || getHeight() == 0) return;
        PdfRenderer r = renderer;
        int gen = generation, req = sharpRequest, w = getWidth(), h = getHeight();
        int first = firstVisible, last = lastVisible;
        float z = zoom, ox = x, oy = y;
        float[] t = tops, ra = ratios;
        worker.execute(() -> {
            if (gen != generation || req != sharpRequest) return;
            Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(b);
            for (int i = first; i <= last; i++) {
                float top = t[i] * z - oy, height = ra[i] * w * z;
                Rect clip = new Rect(0, Math.max(0, Math.round(top)), w, Math.min(h, Math.round(top + height)));
                if (clip.isEmpty()) continue;
                canvas.drawRect(clip, white);
                try (PdfRenderer.Page p = r.openPage(i)) {
                    Matrix m = new Matrix();
                    m.setScale(w * z / p.getWidth(), height / p.getHeight());
                    m.postTranslate(-ox, top);
                    p.render(b, clip, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                } catch (RuntimeException ignored) {
                    // Viz requestPage.
                }
            }
            post(() -> {
                if (gen != generation || req != sharpRequest) return;
                sharp = b;
                sharpZoom = z;
                sharpX = ox;
                sharpY = oy;
                invalidate();
            });
        });
    }
}
