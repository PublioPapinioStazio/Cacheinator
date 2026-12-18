package org.ppstazio.cacheinator;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.Set;

/**
 * Le spunte delle due colonne, ricordate fra un'apertura e l'altra dell'app: lo scopo di
 * Cacheinator e' non dover rifare a mano la stessa cosa tutte le volte, e la scelta delle app
 * e' la prima cosa che non va rifatta.
 *
 * Una regola lega le due colonne: un'app da interrompere ha sempre anche la cache da svuotare,
 * perche' non c'e' caso in cui si voglia l'una senza l'altra. La regola sta qui, nei dati, e
 * non solo nella schermata: cosi' la vede allo stesso modo anche chi costruisce la sequenza.
 * Togliere «Interrompi» invece lascia la cache com'e': una spunta che si vede non sparisce da
 * sola.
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
        // Le spunte salvate prima della regola potrebbero non rispettarla: si sistemano subito.
        if (cache.addAll(stop)) {
            save();
        }
    }

    boolean isStopSelected(String packageName) {
        return stop.contains(packageName);
    }

    boolean isCacheSelected(String packageName) {
        return cache.contains(packageName);
    }

    /** Spuntare «Interrompi» spunta anche la cache; toglierlo lascia la cache com'e'. */
    void setStopSelected(String packageName, boolean selected) {
        boolean changed = selected ? stop.add(packageName) : stop.remove(packageName);
        if (selected) {
            changed |= cache.add(packageName);
        }
        if (changed) {
            save();
        }
    }

    /**
     * La cache di un'app da interrompere non si puo' togliere: la schermata lo impedisce gia',
     * qui lo si garantisce.
     */
    void setCacheSelected(String packageName, boolean selected) {
        if (!selected && stop.contains(packageName)) {
            return;
        }
        boolean changed = selected ? cache.add(packageName) : cache.remove(packageName);
        if (changed) {
            save();
        }
    }

    private void save() {
        // Si riscrivono tutte e due: costa niente e toglie il dubbio su quale sia cambiata.
        prefs.edit()
                .putStringSet(KEY_STOP, new HashSet<>(stop))
                .putStringSet(KEY_CACHE, new HashSet<>(cache))
                .apply();
    }
}
