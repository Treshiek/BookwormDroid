package bw.engine;

/** Decodes image bytes to ARGB. Desktop uses ImageIO, Android uses BitmapFactory. */
public interface Decoder {
    /** the decoded image, or null when the format is not supported (JPEG-2000 on a plain JDK). */
    Image decode(byte[] data);

    final class Image {
        public final int w, h;
        /** ARGB, row-major */
        public final int[] px;

        public Image(int w, int h, int[] px) { this.w = w; this.h = h; this.px = px; }
    }
}
