package bw.harness;

import bw.engine.Engine;
import bw.engine.Surface;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;

/**
 * Headless smoke test for {@link Engine}: boots, runs a few seconds of frames, and reports that the
 * draw path actually touched the software surface.
 *
 * <pre>java -cp out bw.harness.EngineTest [pak-or-dir]</pre>
 */
public final class EngineTest {
    public static void main(String[] args) throws Exception {
        Path pak = Paths.get(args.length > 0 ? args[0] : "main.pak");
        Map<String, byte[]> files = Pak.load(pak);
        byte[] mainChunk = Boot.find(files, "scripts/main.luc");
        if (mainChunk == null) throw new IllegalStateException("scripts/main.luc not found");

        Engine engine = Engine.open(files, new AwtDecoder(), null,
                name -> Boot.resolve(files, name), mainChunk);
        System.out.println("engine: " + engine.width + "x" + engine.height);

        // the app opens on the title screen: draw it once, then run the book/battle path
        engine.tick();
        engine.enterBook();

        int before = Surface.blitCalls;
        engine.runFor(1500);
        int blits = Surface.blitCalls - before;
        System.out.println("updates=" + engine.updates() + " blits=" + blits
                + " images=" + engine.resources.decodedImages
                + " failed=" + engine.resources.decodeFailures);
        if (blits == 0) throw new IllegalStateException("engine drew nothing");
        System.out.println("engine smoke: ok");
    }
}
