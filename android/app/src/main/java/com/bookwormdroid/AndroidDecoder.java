package com.bookwormdroid;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import bw.engine.Decoder;

/** Decodes pak images with Android's BitmapFactory instead of desktop ImageIO. */
public final class AndroidDecoder implements Decoder {
    @Override
    public Image decode(byte[] data) {
        Bitmap bmp = BitmapFactory.decodeByteArray(data, 0, data.length);
        if (bmp == null) return null;
        int w = bmp.getWidth(), h = bmp.getHeight();
        int[] px = new int[w * h];
        bmp.getPixels(px, 0, w, 0, 0, w, h);
        bmp.recycle();
        return new Image(w, h, px);
    }
}
