package daggry.loader;

import net.minecraft.server.level.ServerPlayer;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

class Side {
    static volatile Side now = new Side();

    Executor main() {
        return Runnable::run;
    }

    void show(String text, boolean bad) {}

    boolean shows(ServerPlayer player) {
        return false;
    }

    boolean offers(String item) {
        return true;
    }

    boolean keepsGoing() {
        return false;
    }

    Reload.When when() {
        return Reload.When.NOW;
    }

    CompletableFuture<Void> pictures() {
        return CompletableFuture.completedFuture(null);
    }

    void errors() {}

    ModClient.Screen screen() {
        return null;
    }
}
