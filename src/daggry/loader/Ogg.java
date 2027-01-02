package daggry.loader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

record Ogg(int channels, double seconds, String problem) {
    private static final int BIGGEST = 100_000_000, PAGE = 27, STARTS = 2, CHECK = 0x04C11DB7;
    private static final int[] TABLE = new int[256];
    private static final String CONVERT = ". convert it to .ogg with something like audacity, renaming isn't enough", MORE = "it has more in it than one sound, like a picture or a second song. save only the sound";

    static {
        for (int i = 0; i < 256; i++) {
            TABLE[i] = i << 24;
            for (int bit = 0; bit < 8; bit++) TABLE[i] = TABLE[i] << 1 ^ (TABLE[i] < 0 ? CHECK : 0);
        }
    }

    private static Ogg broken(String why) {
        return new Ogg(0, 0, why);
    }

    static Ogg read(Path file) {
        try {
            return Files.size(file) > BIGGEST ? broken("it's bigger than 100 MB") : read(Files.readAllBytes(file));
        } catch (IOException error) {
            return broken("it can't be read");
        }
    }

    private static boolean has(byte[] in, int at, String text) {
        byte[] what = text.getBytes(StandardCharsets.ISO_8859_1);
        if (at < 0 || at + what.length > in.length) return false;
        for (int i = 0; i < what.length; i++) if (in[at + i] != what[i]) return false;
        return true;
    }

    private static long number(byte[] in, int at, int bytes) {
        long number = 0;
        for (int i = bytes - 1; i >= 0; i--) number = number << 8 | in[at + i] & 0xFF;
        return number;
    }

    private static String other(byte[] in) {
        int start = in.length > 1 ? (in[0] & 0xFF) << 8 | in[1] & 0xFF : 0;
        if (has(in, 0, "ID3") || (start & 0xFFE0) == 0xFFE0 && (start & 0x0006) != 0) return "it's an mp3";
        if (has(in, 0, "RIFF")) return "it's a wav";
        if (has(in, 0, "fLaC")) return "it's a flac";
        if (has(in, 4, "ftyp")) return "it's an m4a or mp4";
        if (has(in, 0, "MThd")) return "it's a midi";
        if (has(in, 0, "FORM")) return "it's an aiff";
        if (has(in, 0, "\u001A\u0045\u00DF\u00A3")) return "it's a webm or mkv";
        if (has(in, 0, "0&\u00B2u")) return "it's a wma";
        if ((start & 0xFFF6) == 0xFFF0) return "it's an aac";
        return null;
    }

    private static boolean page(byte[] in) {
        for (int i = 0; i < Math.min(in.length, 64); i++) if (in[i] == '<') return true;
        return false;
    }

    static Ogg read(byte[] in) {
        if (in.length == 0) return broken("it's empty");
        if (!has(in, 0, "OggS")) {
            String other = other(in);
            return broken(other != null ? other + " with another name" + CONVERT : page(in) ? "it's a web page, the download didn't work" : "it isn't a sound");
        }
        int at = PAGE + (in.length < PAGE ? 0 : in[PAGE - 1] & 0xFF);
        if (at + 30 > in.length) return broken("it's cut off");
        if (!has(in, at, "\u0001vorbis")) {
            String kind = has(in, at, "OpusHead") ? "opus" : has(in, at, "\u007FFLAC") ? "flac" : has(in, at, "Speex") ? "speex" : null;
            return broken(kind == null ? MORE : "it's an .ogg with " + kind + " inside, minecraft needs vorbis. save it again with something like audacity");
        }
        int channels = in[at + 11] & 0xFF;
        long rate = number(in, at + 12, 4), serial = number(in, 14, 4), samples = 0;
        if (channels < 1 || rate < 1 || rate > Integer.MAX_VALUE) return broken("it's damaged");
        if (channels > 2) return broken("it has " + channels + " channels, minecraft only plays mono and stereo");
        for (int page = 0, next; page < in.length; page = next) {
            if (!has(in, page, "OggS")) return broken("it's damaged");
            next = next(in, page);
            if (next < 0) break;
            if (number(in, page + 14, 4) != serial || page > 0 && (in[page + 5] & STARTS) != 0) return broken(MORE);
            if (check(in, page, next) != (int) number(in, page + 22, 4)) return broken("it's damaged");
            samples = Math.max(samples, number(in, page + 6, 8));
        }
        return samples == 0 ? broken("there's nothing in it, or it's cut off") : new Ogg(channels, samples / (double) rate, null);
    }

    private static int next(byte[] in, int page) {
        if (page + PAGE > in.length) return -1;
        int parts = in[page + PAGE - 1] & 0xFF, next = page + PAGE + parts;
        if (next > in.length) return -1;
        for (int i = 0; i < parts; i++) next += in[page + PAGE + i] & 0xFF;
        return next > in.length ? -1 : next;
    }

    private static int check(byte[] in, int from, int to) {
        int sum = 0;
        for (int i = from; i < to; i++) sum = sum << 8 ^ TABLE[sum >>> 24 ^ (i - from >= 22 && i - from < 26 ? 0 : in[i] & 0xFF)];
        return sum;
    }

    boolean stereo() {
        return channels == 2;
    }
}
