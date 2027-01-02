package daggry.loader;

import net.minecraft.world.level.block.state.properties.Property;

import java.util.List;
import java.util.Optional;

final class Words extends Property<String> {
    private final List<String> words;

    Words(List<String> words) {
        super("state", String.class);
        this.words = words.stream().map(String::intern).toList();
    }

    @Override
    public List<String> getPossibleValues() {
        return words;
    }

    @Override
    public String getName(String word) {
        return word;
    }

    @Override
    public Optional<String> getValue(String word) {
        int at = words.indexOf(word);
        return at < 0 ? Optional.empty() : Optional.of(words.get(at));
    }

    public int getInternalIndex(String word) {
        return words.indexOf(word);
    }

    @Override
    public boolean equals(Object other) {
        return this == other || other instanceof Words one && words.equals(one.words);
    }

    @Override
    public int generateHashCode() {
        return 31 * super.generateHashCode() + words.hashCode();
    }
}
