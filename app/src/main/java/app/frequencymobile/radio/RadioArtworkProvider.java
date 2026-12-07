package app.frequencymobile.radio;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.util.Log;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.List;

/** Serves bundled radio artwork to media hosts. */
public final class RadioArtworkProvider extends ContentProvider {
    private static final int TILE_SIZE = 384;
    private record Tile(String asset, int background) {}

    static Uri gameUri(Context context, Catalog.Game game) {
        return uri(context).appendPath("games").appendPath(game.id).build();
    }

    static Uri stationUri(Context context, Catalog.Station station) {
        return uri(context).appendPath("stations").appendPath(station.id).build();
    }

    private static Uri.Builder uri(Context context) {
        return new Uri.Builder().scheme("content").authority(context.getPackageName() + ".artwork");
    }

    @Override public boolean onCreate() { return true; }

    @Override public AssetFileDescriptor openAssetFile(Uri uri, String mode) throws FileNotFoundException {
        Tile tile = tile(uri);
        if (!"r".equals(mode) || tile == null) throw new FileNotFoundException(uri.toString());
        ParcelFileDescriptor pipe = openPipeHelper(uri, "image/jpeg", Bundle.EMPTY, tile,
                (descriptor, imageUri, type, options, art) -> writeTile(descriptor, art));
        return new AssetFileDescriptor(pipe, 0, AssetFileDescriptor.UNKNOWN_LENGTH);
    }

    @Override public String getType(Uri uri) {
        return tile(uri) == null ? null : "image/jpeg";
    }

    private Tile tile(Uri uri) {
        List<String> parts = uri.getPathSegments();
        if (parts.size() != 2) return null;
        Catalog catalog = Catalog.get(getContext());
        if ("stations".equals(parts.get(0))) {
            Catalog.Station station = catalog.station(parts.get(1));
            return station == null ? null : new Tile(station.logo(), station.darkLogo ? 0xffc5cddb : 0xff1b2434);
        }
        if ("games".equals(parts.get(0))) {
            for (Catalog.Game game : catalog.games) {
                if (game.id.equals(parts.get(1))) return new Tile(game.art("badge"), 0xff1b2434);
            }
        }
        return null;
    }

    private void writeTile(ParcelFileDescriptor descriptor, Tile tile) {
        // Media hosts can stretch rectangular source images to a square. Letterbox them here.
        try (var output = new ParcelFileDescriptor.AutoCloseOutputStream(descriptor)) {
            Bitmap logo = Artwork.logo(getContext(), tile.asset());
            if (logo == null) return;
            Bitmap image = Bitmap.createBitmap(TILE_SIZE, TILE_SIZE, Bitmap.Config.ARGB_8888);
            try {
                Canvas canvas = new Canvas(image);
                canvas.drawColor(tile.background());
                float scale = TILE_SIZE * .82f / Math.max(logo.getWidth(), logo.getHeight());
                float width = logo.getWidth() * scale, height = logo.getHeight() * scale;
                float x = (TILE_SIZE - width) / 2, y = (TILE_SIZE - height) / 2;
                canvas.drawBitmap(logo, null, new RectF(x, y, x + width, y + height),
                        new Paint(Paint.FILTER_BITMAP_FLAG));
                image.compress(Bitmap.CompressFormat.JPEG, 94, output);
            } finally {
                image.recycle();
            }
        } catch (IOException error) {
            Log.d("RadioArtwork", "Artwork stream ended", error);
        }
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection,
            String[] selectionArgs, String sortOrder) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection,
            String[] selectionArgs) { throw new UnsupportedOperationException(); }
}
