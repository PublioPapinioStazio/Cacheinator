package org.ppstazio.cacheinator;

import android.graphics.Rect;
import android.util.Log;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Le primitive con cui il servizio guarda e tocca l'interfaccia delle Impostazioni.
 *
 * Stanno tutte qui perche' sono il punto pericoloso del programma: nella pagina di una app il
 * tasto accanto a quello che forza l'interruzione e' quello che disinstalla, e nella pagina
 * dell'archiviazione quello accanto al tasto della cache cancella i dati e i login. Nessun
 * metodo di questa classe ragiona per posizione, per indice o per coordinate sullo schermo:
 * solo per testo esatto. L'unico elemento senza testo che si tocca e' un interruttore, e lo
 * si riconosce perche' e' l'unica cosa spuntabile nella stessa riga di un testo esatto.
 */
final class NodeFinder {

    /** Quanti antenati si risalgono al massimo cercando quello che riceve il tocco. */
    private static final int MAX_ANCESTORS = 6;

    /** Esito di un tentativo di tocco, gia' pronto per finire nel riepilogo. */
    enum Click { DONE, NOT_FOUND, DISABLED, FORBIDDEN, FAILED }

    /** Esito della ricerca di un interruttore: vedi {@link #toggleFor}. */
    static final class Toggle {

        static final Toggle NONE = new Toggle(null, false);
        static final Toggle REFUSED = new Toggle(null, true);

        /** L'interruttore; null se non c'e' o se non lo si deve toccare. */
        final AccessibilityNodeInfo node;
        /** Vero se nella sua riga c'e' un testo vietato: la schermata non e' quella attesa. */
        final boolean forbidden;

        private Toggle(AccessibilityNodeInfo node, boolean forbidden) {
            this.node = node;
            this.forbidden = forbidden;
        }
    }

    private NodeFinder() { }

    /**
     * L'interruttore che sta nella stessa riga del testo esatto label.
     *
     * Nelle Impostazioni di Android 16 riga e interruttore sono due bersagli distinti: toccare
     * la riga apre un'altra pagina, e a cambiare lo stato e' solo l'interruttore, che non ha
     * testo. Quindi si cerca il testo, si risale alla riga che reagisce al tocco e li' dentro si
     * prende l'unico elemento spuntabile. Se ce n'e' piu' di uno, o nessuno, non si sceglie a
     * caso: si dice di non averlo trovato.
     */
    static Toggle toggleFor(AccessibilityNodeInfo root, String label, List<String> forbidden) {
        AccessibilityNodeInfo title = findExact(root, label);
        AccessibilityNodeInfo row = title != null ? clickableAncestor(title) : null;
        if (row == null) {
            return Toggle.NONE;
        }
        String danger = forbiddenInside(row, forbidden);
        if (danger != null) {
            Log.w(MainActivity.TAG, "non tocco l'interruttore di [" + label
                    + "]: nella sua riga c'e' anche [" + danger + "]");
            return Toggle.REFUSED;
        }
        List<AccessibilityNodeInfo> checkables = new ArrayList<>();
        collectCheckables(row, checkables);
        if (checkables.size() != 1) {
            Log.w(MainActivity.TAG, "nella riga di [" + label + "] ci sono "
                    + checkables.size() + " interruttori invece di uno");
            return Toggle.NONE;
        }
        return new Toggle(checkables.get(0), false);
    }

    /**
     * Il nodo il cui testo e' **esattamente** quello cercato, oppure null.
     *
     * La ricerca di Android non basta da sola: confronta per "contiene" e guarda anche la
     * descrizione del nodo, quindi cercando il testo del tasto della cache tornerebbe pure la
     * voce di menu che lo contiene, e cercando una parola sola si rischia di prendere il
     * tasto accanto. Serve solo a restringere i candidati; a scegliere e' l'uguaglianza qui
     * sotto, che ignora maiuscole e spazi perche' un tema puo' scrivere i tasti tutti in
     * maiuscolo mentre la ricerca guarda il testo originale.
     *
     * Fra piu' candidati vince quello che si puo' gia' premere: nel modo in cui Android 16
     * disegna questi tasti lo stesso testo compare due volte, su un riquadro che non reagisce
     * al tocco e sul bottone vero, ed e' quest'ultimo che serve.
     */
    static AccessibilityNodeInfo findExact(AccessibilityNodeInfo root, String text) {
        if (root == null || text == null) {
            return null;
        }
        List<AccessibilityNodeInfo> candidates = root.findAccessibilityNodeInfosByText(text);
        if (candidates == null) {
            return null;
        }
        AccessibilityNodeInfo fallback = null;
        for (AccessibilityNodeInfo node : candidates) {
            if (!matches(node.getText(), text) && !matches(node.getContentDescription(), text)) {
                continue;
            }
            if (node.isClickable()) {
                return node;
            }
            if (fallback == null) {
                fallback = node;
            }
        }
        return fallback;
    }

    /** Vero se a schermo c'e' un nodo con esattamente quel testo. */
    static boolean contains(AccessibilityNodeInfo root, String text) {
        return findExact(root, text) != null;
    }

    /** Preme il nodo trovato, dopo tutti i controlli del caso. */
    static Click click(AccessibilityNodeInfo target, List<String> forbidden, String what) {
        if (target == null) {
            return Click.NOT_FOUND;
        }
        // La finestra puo' cambiare in qualsiasi momento: un nodo letto un attimo fa puo'
        // gia' non esistere piu', e premerlo finirebbe su cio' che nel frattempo ne ha preso
        // il posto. refresh() dice se e' ancora quello di prima.
        if (!target.refresh()) {
            return Click.NOT_FOUND;
        }
        if (!target.isEnabled()) {
            return Click.DISABLED;
        }
        AccessibilityNodeInfo clickable = clickableAncestor(target);
        if (clickable == null) {
            return Click.NOT_FOUND;
        }
        if (!clickable.isEnabled()) {
            return Click.DISABLED;
        }
        // Ultimo controllo prima di toccare: risalendo si puo' essere finiti su un riquadro
        // che contiene anche il tasto pericoloso vicino. In quel caso non si preme niente.
        String danger = forbiddenInside(clickable, forbidden);
        if (danger != null) {
            Log.w(MainActivity.TAG, "non premo [" + what + "]: li' dentro c'e' anche ["
                    + danger + "]");
            return Click.FORBIDDEN;
        }
        Log.i(MainActivity.TAG, "premo [" + what + "] " + describe(clickable));
        return clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                ? Click.DONE : Click.FAILED;
    }

    /**
     * Fa scorrere in avanti la prima lista che accetta di scorrere. Non c'e' nessun ripiego a
     * gesto: il servizio non ha la facolta' di produrre tocchi, e se non si scorre cosi' non
     * si scorre affatto.
     */
    static boolean scrollForward(AccessibilityNodeInfo root) {
        List<AccessibilityNodeInfo> scrollables = new ArrayList<>();
        collectScrollables(root, scrollables);
        for (AccessibilityNodeInfo scrollable : scrollables) {
            if (scrollable.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) {
                return true;
            }
        }
        return false;
    }

    /** Tutti i testi visibili, per scrivere nel registro cosa c'era davvero a schermo. */
    static List<String> collectTexts(AccessibilityNodeInfo root) {
        List<String> texts = new ArrayList<>();
        collectTexts(root, texts);
        return texts;
    }

    /** Il primo antenato che reagisce al tocco, partendo dal nodo stesso. */
    private static AccessibilityNodeInfo clickableAncestor(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo current = node;
        for (int level = 0; level < MAX_ANCESTORS && current != null; level++) {
            if (current.isClickable()) {
                return current;
            }
            current = current.getParent();
        }
        return null;
    }

    /** Il primo testo vietato trovato dentro il nodo, oppure null se non ce ne sono. */
    private static String forbiddenInside(AccessibilityNodeInfo node, List<String> forbidden) {
        List<String> texts = new ArrayList<>();
        collectTexts(node, texts);
        for (String text : texts) {
            for (String danger : forbidden) {
                if (matches(text, danger)) {
                    return danger;
                }
            }
        }
        return null;
    }

    private static void collectTexts(AccessibilityNodeInfo node, List<String> out) {
        if (node == null) {
            return;
        }
        add(out, node.getText());
        add(out, node.getContentDescription());
        for (int i = 0; i < node.getChildCount(); i++) {
            collectTexts(node.getChild(i), out);
        }
    }

    private static void add(List<String> out, CharSequence text) {
        if (text == null) {
            return;
        }
        String value = text.toString().trim();
        if (!value.isEmpty() && !out.contains(value)) {
            out.add(value);
        }
    }

    private static void collectCheckables(AccessibilityNodeInfo node,
                                          List<AccessibilityNodeInfo> out) {
        if (node == null) {
            return;
        }
        if (node.isCheckable()) {
            out.add(node);
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            collectCheckables(node.getChild(i), out);
        }
    }

    private static void collectScrollables(AccessibilityNodeInfo node,
                                           List<AccessibilityNodeInfo> out) {
        if (node == null) {
            return;
        }
        if (node.isScrollable()) {
            out.add(node);
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            collectScrollables(node.getChild(i), out);
        }
    }

    /** Com'e' fatto un nodo, per il registro: serve solo a rendere leggibile il collaudo. */
    private static String describe(AccessibilityNodeInfo node) {
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        return node.getClassName() + " " + node.getViewIdResourceName() + " " + bounds;
    }

    private static boolean matches(CharSequence actual, String expected) {
        if (actual == null) {
            return false;
        }
        return actual.toString().trim().toLowerCase(Locale.ITALIAN)
                .equals(expected.trim().toLowerCase(Locale.ITALIAN));
    }
}
