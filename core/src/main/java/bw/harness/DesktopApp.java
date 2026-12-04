package bw.harness;

import bw.engine.Engine;

import javax.imageio.ImageIO;
import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;

/**
 * Desktop window host: runs the game in a Swing frame using the same platform-neutral
 * {@link Engine} the Android view uses. This is a convenience/preview front end; the core has no
 * AWT dependency.
 *
 * <pre>java -cp out bw.harness.DesktopApp [pak-or-dir]</pre>
 */
public final class DesktopApp {
    public static void main(String[] args) throws Exception {
        Path pak = Paths.get(args.length > 0 ? args[0] : "main.pak");
        Map<String, byte[]> files = Pak.load(pak);
        byte[] mainChunk = Boot.find(files, "scripts/main.luc");
        if (mainChunk == null) throw new IllegalStateException("scripts/main.luc not found");

        java.io.File profile = new java.io.File(System.getProperty("user.home"), ".bookwormdroid/profile.txt");
        Engine engine = Engine.open(files, new AwtDecoder(), profile,
                name -> Boot.resolve(files, name), mainChunk);
        engine.setExitAction(() -> System.exit(0));

        SwingUtilities.invokeLater(() -> {
            JFrame frame = new JFrame("BookwormDroid");
            frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
            GamePanel panel = new GamePanel(engine);
            frame.add(panel);
            frame.pack();
            frame.setLocationRelativeTo(null);
            frame.setVisible(true);
            panel.start();
        });
    }

    private static final class GamePanel extends JPanel {
        private final Engine engine;
        private final BufferedImage frame;

        GamePanel(Engine engine) {
            this.engine = engine;
            this.frame = new BufferedImage(engine.width, engine.height, BufferedImage.TYPE_INT_ARGB);
            setPreferredSize(new Dimension(engine.width, engine.height));
            setFocusable(true);
            MouseAdapter mouse = new MouseAdapter() {
                private void at(MouseEvent e) {
                    double sx = engine.width / (double) getWidth();
                    double sy = engine.height / (double) getHeight();
                    int x = (int) (e.getX() * sx), y = (int) (e.getY() * sy);
                    if (e.getID() == MouseEvent.MOUSE_MOVED || e.getID() == MouseEvent.MOUSE_DRAGGED)
                        engine.mouseMove(x, y);
                    else if (e.getID() == MouseEvent.MOUSE_PRESSED) engine.mouseDown(x, y);
                    else if (e.getID() == MouseEvent.MOUSE_RELEASED) engine.mouseUp(x, y);
                }
                @Override public void mouseMoved(MouseEvent e) { at(e); }
                @Override public void mouseDragged(MouseEvent e) { at(e); }
                @Override public void mousePressed(MouseEvent e) { at(e); }
                @Override public void mouseReleased(MouseEvent e) { at(e); }
            };
            addMouseListener(mouse);
            addMouseMotionListener(mouse);
        }

        void start() {
            Timer timer = new Timer(1000 / bw.engine.GameLoop.UPDATES_PER_SECOND, e -> {
                engine.tick();
                frame.setRGB(0, 0, engine.width, engine.height, engine.surface.px, 0, engine.width);
                repaint();
            });
            timer.start();
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            g.drawImage(frame, 0, 0, getWidth(), getHeight(), null);
        }
    }
}
