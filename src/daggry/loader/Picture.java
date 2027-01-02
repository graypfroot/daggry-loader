package daggry.loader;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;

record Picture(boolean tall, boolean holes, boolean glassy) {
    private static final Picture NONE = new Picture(false, false, false);

    static Picture read(Path file) {
        if (!Files.isRegularFile(file)) return NONE;
        try (InputStream in = Files.newInputStream(file)) {
            ImageIO.setUseCache(false);
            BufferedImage image = ImageIO.read(in);
            if (image == null) return NONE;
            boolean holes = false, glassy = false;
            for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++) {
                int alpha = image.getRGB(x, y) >>> 24;
                holes |= alpha == 0;
                glassy |= alpha > 0 && alpha < 255;
            }
            return new Picture(image.getHeight() == image.getWidth() * 2, holes, glassy);
        } catch (IOException | RuntimeException | LinkageError unreadable) {
            return NONE;
        }
    }

    boolean clear() {
        return holes || glassy;
    }
}
