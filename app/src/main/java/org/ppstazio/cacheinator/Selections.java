package org.ppstazio.cacheinator;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.Set;

/**
 * Le spunte delle due colonne, ricordate fra un'apertura e l'altra dell'app: lo scopo di
 * Cacheinator e' non dover rifare a mano la stessa cosa tutte le volte, e la scelta delle app
 * e' la prima cosa che non va rifatta.
 */
final class Selections {

    private static final String PREFS = "selezioni";
    private static final String KEY_STOP = "interrompi";
    private static final String KEY_CACHE = "svuota_cache";

    private final SharedPreferences prefs;
    private final Set<String> stop;
    private final Set<String> cache;

    Selections(Context context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        // L'insieme restituito da getStringSet non si deve modificare: Android lo dichiara
        // esplicitamente, e cambiarlo sul posto darebbe un risultato imprevedibile.
        stop = new HashSet<>(prefs.getStringSet(KEY_STOP, new HashSet<String>()));
        cache = new HashSet<>(prefs.getStringSet(KEY_CACHE, new HashSet<String>()));
    }

    boolean isStopSelected(String packageName) {
        return stop.contains(packageName);
    }

    boolean isCacheSelected(String packageName) {
        return cache.contains(packageName);
    }

    void setStopSelected(String packageName, boolean selected) {
        change(stop, packageName, selected);
    }

    void setCacheSelected(String packageName, boolean selected) {
        change(cache, packageName, selected);
    }

    private void change(Set<String> target, String packageName, boolean selected) {
        boolean changed = selected ? target.add(packageName) : target.remove(packageName);
        if (!changed) {
            return;
        }
        // Si riscrivono tutte e due: costa niente e toglie il dubbio su quale sia cambiata.
        prefs.edit()
                .putStringSet(KEY_STOP, new HashSet<>(stop))
                .putStringSet(KEY_CACHE, new HashSet<>(cache))
                .apply();
    }
}
