package dev.xave.reader;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

/** The "Xave later" share target: it queues the shared link and leaves you in the app you shared from. */
public class ShareLater extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        // Apps may share styled text, which getStringExtra reads as null.
        CharSequence shared = Intent.ACTION_SEND.equals(getIntent().getAction()) ? getIntent().getCharSequenceExtra(Intent.EXTRA_TEXT) : null;
        String link = shared == null ? null : ReaderDocument.sharedLink(shared.toString());
        String message;
        if (link == null) message = "The shared text doesn't contain a web link.";
        else if (!ReaderDocument.capturable(link)) message = "Xave saves only secure (https) pages.";
        else {
            try {
                message = new ShareQueue(getFilesDir()).add(ReaderDocument.loadable(link))
                    ? "Queued.\nIt saves in the background." : "Already queued.\nIt saves in the background.";
            } catch (Exception e) {
                message = "Couldn't queue this link.\nCheck available storage.";
            }
            CaptureJob.schedule(getApplicationContext());
        }
        Toast.makeText(getApplicationContext(), message, Toast.LENGTH_LONG).show();
        finish();
    }
}
