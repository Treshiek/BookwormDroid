package com.bookwormdroid;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.Map;

import bw.engine.Engine;
import bw.harness.Boot;
import bw.harness.Pak;

/**
 * Data-less shell: on first launch it asks for the user's own main.pak through the Storage Access
 * Framework, then boots the portable engine and shows it in a {@link GameView}.
 */
public final class MainActivity extends Activity {
    private static final int PICK_PAK = 1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(message(getString(R.string.choose_pak)));
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*"), PICK_PAK);
    }

    private TextView message(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(18f);
        tv.setPadding(48, 48, 48, 48);
        return tv;
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != PICK_PAK || resultCode != RESULT_OK || data == null) {
            setContentView(message(getString(R.string.choose_pak)));
            return;
        }
        Uri uri = data.getData();
        if (uri == null) return;
        setContentView(message(getString(R.string.booting)));
        new Thread(() -> boot(uri), "bookworm-boot").start();
    }

    private void boot(Uri uri) {
        try {
            String abi = NativeAbi.abi();
            if (!"arm64-v8a".equals(abi)) throw new IOException("unexpected ABI " + abi);
            byte[] raw = readAll(uri);
            Map<String, byte[]> files = Pak.loadBytes(raw);
            byte[] mainChunk = Boot.find(files, "scripts/main.luc");
            if (mainChunk == null) throw new IOException("scripts/main.luc not found in pak");

            File profile = new File(getFilesDir(), "profile.txt");
            Engine engine = Engine.open(files, new AndroidDecoder(), profile,
                    name -> Boot.resolve(files, name), mainChunk);
            engine.setExitAction(() -> runOnUiThread(this::finish));
            GameView view = new GameView(this, engine);
            runOnUiThread(() -> setContentView(view));
        } catch (Throwable t) {
            runOnUiThread(() -> setContentView(message(getString(R.string.error_prefix) + t)));
        }
    }

    private byte[] readAll(Uri uri) throws IOException {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("cannot open " + uri);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }
}
