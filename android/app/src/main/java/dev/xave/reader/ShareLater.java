package dev.xave.reader;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

/** The "Xave later" share target: it queues the shared link and leaves you in the app you shared from. */
public class ShareLater extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        String link = Intent.ACTION_SEND.equals(getIntent().getAction()) ? ReaderDocument.sharedLink(getIntent().getStringExtra(Intent.EXTRA_TEXT)) : null;
        String message;
        if (link == null) message = "The shared text doesn't contain a web link.";
        else if (!ReaderDocument.capturable(link)) message = "Xave saves only secure (https) pages.";
        else {
            try {
                message = new ShareQueue(getFilesDir()).add(ReaderDocument.loadable(link))
                    ? "Queued.\nIt saves when you open Xave." : "Already queued.\nIt saves when you open Xave.";
            } catch (Exception e) {
                message = "Couldn't queue this link.\nCheck available storage.";
            }
        }
        Toast.makeText(getApplicationContext(), message, Toast.LENGTH_LONG).show();
        finish();
    }
}
