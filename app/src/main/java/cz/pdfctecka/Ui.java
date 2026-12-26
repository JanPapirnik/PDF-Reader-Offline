package cz.pdfctecka;

import android.app.Activity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.LinearLayout;

final class Ui {
    private Ui() {}

    static int dp(Activity a, int v) {
        return Math.round(v * a.getResources().getDisplayMetrics().density);
    }

    /** Svislý kořen, který se vyhne stavové liště, navigaci a výřezu kamery. */
    static LinearLayout root(Activity a) {
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        a.getWindow().getDecorView().setSystemUiVisibility(
                a.getWindow().getDecorView().getSystemUiVisibility()
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        root.setOnApplyWindowInsetsListener((v, in) -> {
            int cl = 0, ct = 0, cr = 0;
            if (in.getDisplayCutout() != null) {
                cl = in.getDisplayCutout().getSafeInsetLeft();
                ct = in.getDisplayCutout().getSafeInsetTop();
                cr = in.getDisplayCutout().getSafeInsetRight();
            }
            v.setPadding(Math.max(cl, in.getSystemWindowInsetLeft()),
                    Math.max(ct, in.getSystemWindowInsetTop()),
                    Math.max(cr, in.getSystemWindowInsetRight()),
                    in.getSystemWindowInsetBottom());
            return in.consumeSystemWindowInsets();
        });
        return root;
    }
}
