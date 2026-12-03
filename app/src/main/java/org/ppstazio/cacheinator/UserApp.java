package org.ppstazio.cacheinator;

import android.graphics.drawable.Drawable;

/**
 * Una app dell'elenco: il pacchetto su cui agire, piu' il nome e l'icona da mostrare nella
 * riga. I campi li riempie {@link AppLoader} una volta sola e non cambiano piu'.
 */
final class UserApp {

    final String packageName;
    final String label;
    final Drawable icon;

    UserApp(String packageName, String label, Drawable icon) {
        this.packageName = packageName;
        this.label = label;
        this.icon = icon;
    }
}
