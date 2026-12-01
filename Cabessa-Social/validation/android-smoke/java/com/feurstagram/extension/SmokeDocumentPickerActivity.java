package com.feurstagram.extension;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.TextView;

/** Test-only picker shell: real Activity result, pause/resume and content-URI grant flags. */
public final class SmokeDocumentPickerActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        TextView view = new TextView(this);
        view.setText("Synthetic local document picker\nNo external documents or accounts are used.");
        view.setPadding(40, 100, 40, 40);
        setContentView(view);
    }
    void respond(int result, Uri uri) {
        Intent data = null;
        if (uri != null) {
            data = new Intent().setData(uri);
            data.setClipData(ClipData.newRawUri("Synthetic document", uri));
            data.addFlags(Intent.ACTION_OPEN_DOCUMENT.equals(getIntent().getAction())
                    ? Intent.FLAG_GRANT_READ_URI_PERMISSION : Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        }
        setResult(result, data);
        finish();
    }
}
