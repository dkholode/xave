package dev.xave.reader;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/** Receives the reader's selected text from the WebView's "Highlight" menu item and hands it to the reader. */
public final class HighlightText extends Activity {
    static final String ACTION = "dev.xave.reader.HIGHLIGHT";
    // The text travels here rather than in the intent, since MainActivity is exported and any app can send it this action.
    static volatile String selected;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        CharSequence text = getIntent().getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT);
        if (text != null) {
            selected = text.toString();
            startActivity(new Intent(this, MainActivity.class).setAction(ACTION));
        }
        finish();
    }
}
