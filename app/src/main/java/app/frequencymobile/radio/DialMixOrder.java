package app.frequencymobile.radio;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

final class DialMixOrder {
    private final int[] mixes;
    private final Set<Integer> played = new HashSet<>();
    private int previous;

    DialMixOrder(int[] mixes) {
        this.mixes = mixes;
    }

    int select(Set<Integer> ready, Random random) {
        List<Integer> choices = unplayed(ready);
        if (choices.isEmpty()) {
            played.clear();
            choices = unplayed(ready);
        }
        if (choices.size() > 1) choices.remove(Integer.valueOf(previous));
        return choices.isEmpty() ? 0 : choices.get(random.nextInt(choices.size()));
    }

    void markPlayed(int mix) {
        played.add(mix);
        previous = mix;
    }

    private List<Integer> unplayed(Set<Integer> ready) {
        List<Integer> choices = new ArrayList<>(mixes.length);
        for (int mix : mixes) {
            if (ready.contains(mix) && !played.contains(mix)) choices.add(mix);
        }
        return choices;
    }
}
