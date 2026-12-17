package dev.xave.reader;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.view.ActionMode;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;

/**
 * Turns Xave's own text-processing item in the reader's selection menu into "Highlight".
 *
 * The reader runs without JavaScript, so the selection's text only reaches the app through a text-processing item, which
 * the WebView fills in when tapped. It reads each item's Intent at tap time, so pointing Xave's item at HighlightText keeps
 * "Xave" (import the selection) in other apps' menus while the reader's menu saves a highlight instead.
 */
final class HighlightMenu extends ActionMode.Callback2 {
    private final ActionMode.Callback inner;
    private final Context context;

    HighlightMenu(ActionMode.Callback inner, Context context) {
        this.inner = inner; this.context = context;
    }

    @Override public boolean onCreateActionMode(ActionMode mode, Menu menu) {
        boolean show = inner.onCreateActionMode(mode, menu);
        relabel(menu);
        return show;
    }

    @Override public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
        boolean changed = inner.onPrepareActionMode(mode, menu);
        return relabel(menu) || changed;
    }

    @Override public boolean onActionItemClicked(ActionMode mode, MenuItem item) { return inner.onActionItemClicked(mode, item); }
    @Override public void onDestroyActionMode(ActionMode mode) { inner.onDestroyActionMode(mode); }

    @Override public void onGetContentRect(ActionMode mode, View view, Rect outRect) {
        if (inner instanceof ActionMode.Callback2) ((ActionMode.Callback2)inner).onGetContentRect(mode, view, outRect);
        else super.onGetContentRect(mode, view, outRect);
    }

    private boolean relabel(Menu menu) {
        boolean changed = false;
        for (int i = 0; i < menu.size(); i++) {
            MenuItem item = menu.getItem(i);
            Intent intent = item.getIntent();
            ComponentName target = intent == null ? null : intent.getComponent();
            if (target == null || !context.getPackageName().equals(target.getPackageName())
                || HighlightText.class.getName().equals(target.getClassName())) continue;
            item.setTitle("Highlight");
            item.setIntent(new Intent(intent).setComponent(new ComponentName(context, HighlightText.class)));
            changed = true;
        }
        return changed;
    }
}
