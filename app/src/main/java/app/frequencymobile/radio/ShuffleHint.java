package app.frequencymobile.radio;

enum ShuffleHint {
    NONE, INTRODUCTION, FAVOURITES;

    static ShuffleHint next(boolean hasFavourites, boolean favouritesTipSeen, boolean optedOut) {
        if (hasFavourites && !favouritesTipSeen) return FAVOURITES;
        if (optedOut) return NONE;
        return hasFavourites ? FAVOURITES : INTRODUCTION;
    }
}
