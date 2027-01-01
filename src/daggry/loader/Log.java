package daggry.loader;

final class Log {
    static void say(String text) {
        System.out.println("[daggry] " + text);
    }

    static void bad(String text, Throwable error) {
        System.err.println("[daggry] " + text);
        if (error != null) error.printStackTrace();
    }
}
