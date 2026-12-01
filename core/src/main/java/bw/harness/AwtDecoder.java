package bw.harness;

import bw.engine.Decoder;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;

/** Desktop decoder (ImageIO). Android will supply a BitmapFactory implementation of the same interface. */
public final class AwtDecoder implements Decoder {
    @Override
    public Image decode(byte[] data) {
        try {
            BufferedImage bi = ImageIO.read(new ByteArrayInputStream(data));
            if (bi == null) return null;
            int w = bi.getWidth(), h = bi.getHeight();
            int[] px = new int[w * h];
            bi.getRGB(0, 0, w, h, px, 0, w);
            return new Image(w, h, px);
        } catch (Exception e) {
            return null;
        }
    }
}
