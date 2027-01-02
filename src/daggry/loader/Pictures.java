package daggry.loader;

import com.mojang.blaze3d.platform.NativeImage;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;

final class Pictures {
    static byte[] worn(ModItem item) {
        item.undressed = true;
        if (item.worn == null) return null;
        String why;
        if (!Files.isRegularFile(item.worn)) {
            why = "there's no " + item.worn;
        } else {
            try {
                byte[] png = Files.readAllBytes(item.worn);
                try (NativeImage image = NativeImage.read(new ByteArrayInputStream(png))) {
                    if (image.getWidth() == image.getHeight() * 2) {
                        item.undressed = false;
                        return png;
                    }
                }
                why = item.worn + " has to be twice as wide as high, like 64x32";
            } catch (IOException | RuntimeException error) {
                why = item.worn + " isn't a png";
            }
        }
        Log.bad(item.id() + " looks like " + item.like().substring(10) + " when someone wears it, " + why, null);
        return null;
    }
}
