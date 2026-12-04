package com.bookwormdroid;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import bw.engine.Decoder;

import com.gemalto.jp2.JP2Decoder;

/**
 * Decodes pak images with Android's BitmapFactory instead of desktop ImageIO. The title-screen art
 * is JPEG 2000, which BitmapFactory does not handle, so that falls back to the bundled OpenJPEG.
 */
public final class AndroidDecoder implements Decoder {
    @Override
    public Image decode(byte[] data) {
        Bitmap bmp = BitmapFactory.decodeByteArray(data, 0, data.length);
        if (bmp == null) {
            try {
                bmp = new JP2Decoder(data).decode();
            } catch (Throwable ignored) {
                return null;
            }
        }
        if (bmp == null) return null;
        int w = bmp.getWidth(), h = bmp.getHeight();
        int[] px = new int[w * h];
        bmp.getPixels(px, 0, w, 0, 0, w, h);
        bmp.recycle();
        return new Image(w, h, px);
    }
}
