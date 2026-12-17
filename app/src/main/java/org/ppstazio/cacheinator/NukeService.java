package org.ppstazio.cacheinator;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * Il servizio che ripete da solo quello che l'utente farebbe a mano: apre la pagina di una
 * app nelle Impostazioni, preme il tasto che ne forza l'interruzione e conferma, poi entra
 * nella voce dell'archiviazione e preme il tasto che svuota la cache. Una app alla volta,
 * nell'ordine dell'elenco, e per ciascuna prima l'interruzione e poi la cache. Per le app che
 * lo chiedono (solo Instagram, vedi MainActivity) c'e' un terzo passo: apre la pagina della
 * batteria e spegne «Consenti l'utilizzo in background», se e' acceso.
 *
 * La sequenza non e' guidata dagli eventi ma da un battito regolare: a ogni battito si guarda
 * cosa c'e' davvero a schermo e si decide il passo successivo. E' il modo piu' robusto,
 * perche' le Impostazioni cambiano pagina in modo asincrono e un evento si puo' perdere o
 * arrivare quando la schermata non e' ancora quella giusta.
 */
public class NukeService extends AccessibilityService {

    /** Ogni quanto si guarda lo schermo. */
    private static final long POLL_MS = 250L;

    /** Quanto si aspetta un singolo passo prima di considerarlo fallito. */
    private static final long STEP_TIMEOUT_MS = 8_000L;

    /** Quanto si aspetta in tutto per una singola app. */
    private static final long APP_TIMEOUT_MS = 40_000L;

    /** Pausa fra un'app e la successiva, perche' le Impostazioni facciano in tempo a cambiare. */
    private static final long GAP_MS = 800L;

    /**
     * Per quanto si tollera di non vedere le Impostazioni a schermo. Un attimo e' normale
     * mentre la pagina si apre o se compare una notifica; se dura, vuol dire che l'utente se
     * n'e' andato altrove, e allora si smette invece di premere tasti su schermate ignote.
     */
    private static final long AWAY_TOLERANCE_MS = 4_000L;

    /** Quanto si attende che Android finisca di calcolare gli ingombri di una app. */
    private static final long SIZE_SETTLE_MS = 1_500L;

    /** Quante volte si prova a far scorrere una pagina per far comparire una voce. */
    private static final int MAX_SCROLLS = 10;

    /**
     * Quanto si lascia alla pagina della batteria per mostrare lo stato vero dell'interruttore
     * prima di credergli quando dice spento: appena aperta, la pagina puo' disegnarlo spento e
     * accenderlo un attimo dopo, quando ha letto le impostazioni dell'app.
     */
    private static final long SWITCH_SETTLE_MS = 1_500L;

    /**
     * Apre la pagina della batteria di una app, la stessa che si raggiunge dalla sua pagina di
     * dettaglio con «Utilizzo della batteria per le app». Non e' fra le costanti pubbliche di
     * Android: per questo, prima di usarla, si controlla che a rispondere siano le Impostazioni.
     */
    private static final String ACTION_BATTERY_DETAILS =
            "android.settings.VIEW_ADVANCED_POWER_USAGE_DETAIL";

    private enum Step {
        IDLE, GAP, WAIT_PAGE, FORCE_STOP, WAIT_CONFIRM, WAIT_STOPPED,
        OPEN_STORAGE, WAIT_STORAGE, CLEAR_CACHE, WAIT_CACHE,
        WAIT_BATTERY_PAGE, BACKGROUND_SWITCH, WAIT_BACKGROUND_OFF
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<NukeQueue.Outcome> outcomes = new ArrayList<>();

    private List<NukeQueue.Job> queue = new ArrayList<>();
    private SettingsText texts;
    private NukeQueue.Job job;
    private Step step = Step.IDLE;
    private int index;
    private int scrolls;
    private long stepStart;
    private long appStart;
    private long lastSeenSettings;
    private String stopResult;
    private String cacheResult;
    private String batteryResult;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (step == Step.IDLE) {
                return;
            }
            try {
                advance();
            } catch (Throwable error) {
                Log.w(MainActivity.TAG, "errore nel passo " + step, error);
                // Senza un'app in corso non c'e' niente da annotare: si chiude e basta.
                if (job != null) {
                    giveUpApp(getString(R.string.report_timeout));
                } else {
                    finish(getString(R.string.report_cause_error), false);
                }
            }
            if (step != Step.IDLE) {
                handler.postDelayed(this, POLL_MS);
            }
        }
    };

    /**
     * Indietro serve solo a chiudere le pagine delle Impostazioni lasciate aperte dalla
     * sequenza: parte qualche istante dopo la fine, e se nel frattempo a schermo c'e' altro,
     * compresa Cacheinator stessa, non si preme.
     */
    private final Runnable back = new Runnable() {
        @Override
        public void run() {
            if (inFront(false)) {
                performGlobalAction(GLOBAL_ACTION_BACK);
            }
        }
    };

    /** Il ritorno in Cacheinator, solo se l'utente non e' passato a un'altra app. */
    private final Runnable reopen = new Runnable() {
        @Override
        public void run() {
            if (inFront(true)) {
                startActivity(new Intent(NukeService.this, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            }
        }
    };

    /**
     * Limita gli eventi alle sole Impostazioni, le uniche su cui il servizio agisce: le altre
     * app, e gli altri servizi di accessibilita' del telefono, non ne risentono. Il pacchetto si
     * chiede ad Android come per i testi, invece di scriverlo nella configurazione. Non toglie
     * la vista del resto: getRootInActiveWindow() continua a dire quale app e' in primo piano,
     * ed e' cosi' che ci si accorge che l'utente e' andato altrove.
     */
    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        String settingsPackage = SettingsText.settingsPackage(this);
        AccessibilityServiceInfo info = getServiceInfo();
        if (settingsPackage != null && info != null) {
            info.packageNames = new String[] { settingsPackage };
            setServiceInfo(info);
        }
        NukeQueue.setService(this);
        Log.i(MainActivity.TAG, "servizio di accessibilita' collegato, eventi limitati a "
                + settingsPackage);
    }

    @Override
    public boolean onUnbind(Intent intent) {
        stop("servizio scollegato");
        NukeQueue.setService(null);
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        stop("servizio terminato");
        NukeQueue.setService(null);
        super.onDestroy();
    }

    /**
     * Qui non si fa niente: la sequenza guarda lo schermo a ogni battito invece di reagire
     * agli eventi, che possono perdersi o arrivare prima che la pagina sia pronta. Android
     * obbliga comunque a dichiarare questo metodo.
     */
    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
    }

    @Override
    public void onInterrupt() {
        stop("interrotto da Android");
    }

    /** Vero mentre una sequenza e' in corso: la schermata non ne fa partire due insieme. */
    boolean isRunning() {
        return step != Step.IDLE;
    }

    /** Avvia la sequenza sulla coda lasciata dalla schermata. Si chiama dal main thread. */
    void start() {
        if (step != Step.IDLE) {
            return;
        }
        texts = SettingsText.read(this);
        if (texts == null) {
            return;
        }
        queue = NukeQueue.takePending();
        outcomes.clear();
        index = 0;
        step = Step.GAP;
        // Il primo battito parte subito: non c'e' nessuna app precedente da cui riprendersi.
        stepStart = 0L;
        Log.i(MainActivity.TAG, "avvio su " + queue.size() + " app");
        handler.removeCallbacks(tick);
        handler.post(tick);
    }

    private void advance() {
        long now = System.currentTimeMillis();
        if (step == Step.GAP) {
            if (now - stepStart >= GAP_MS) {
                startApp();
            }
            return;
        }
        if (now - appStart > APP_TIMEOUT_MS) {
            giveUpApp(getString(R.string.report_timeout));
            return;
        }
        AccessibilityNodeInfo root = getRootInActiveWindow();
        boolean inSettings = root != null
                && texts.settingsPackage.contentEquals(String.valueOf(root.getPackageName()));
        if (!inSettings) {
            if (now - lastSeenSettings > AWAY_TOLERANCE_MS) {
                abort(getString(R.string.report_cause_away), "non siamo piu' nelle Impostazioni");
            }
            return;
        }
        lastSeenSettings = now;
        switch (step) {
            case WAIT_PAGE:     waitPage(root);     break;
            case FORCE_STOP:    forceStop(root);    break;
            case WAIT_CONFIRM:  waitConfirm(root);  break;
            case WAIT_STOPPED:  waitStopped(root);  break;
            case OPEN_STORAGE:  openStorage(root);  break;
            case WAIT_STORAGE:  waitStorage(root);  break;
            case CLEAR_CACHE:   clearCache(root);   break;
            case WAIT_CACHE:    waitCache(root);    break;
            case WAIT_BATTERY_PAGE:   waitBatteryPage(root);   break;
            case BACKGROUND_SWITCH:   backgroundSwitch(root);  break;
            case WAIT_BACKGROUND_OFF: waitBackgroundOff(root); break;
            default: break;
        }
    }

    private void startApp() {
        if (index >= queue.size()) {
            finish(null, true);
            return;
        }
        job = queue.get(index);
        stopResult = null;
        cacheResult = null;
        batteryResult = null;
        scrolls = 0;
        appStart = System.currentTimeMillis();
        lastSeenSettings = appStart;
        // Se e' gia' ferma non c'e' niente da interrompere. Lo stato si rilegge adesso e non
        // quando si e' costruito l'elenco, perche' nel frattempo l'app puo' essere ripartita.
        if (job.stop && isStopped(job.packageName)) {
            stopResult = getString(R.string.report_already_stopped);
        }
        if (!stopPending() && !cachePending()) {
            // Alla pagina della batteria si va direttamente: quella di dettaglio non serve.
            toBatteryOrClose();
            return;
        }
        openDetails(job.packageName);
        enter(Step.WAIT_PAGE);
    }

    /**
     * Si aspetta di vedere il nome dell'app bersaglio: e' la prova di essere sulla sua pagina
     * e non su quella di prima, ancora a schermo mentre la nuova si apre.
     */
    private void waitPage(AccessibilityNodeInfo root) {
        if (!NodeFinder.contains(root, job.label)) {
            if (timedOut()) {
                logScreen(root);
                giveUpApp(getString(R.string.report_no_page));
            }
            return;
        }
        enter(stopPending() ? Step.FORCE_STOP : Step.OPEN_STORAGE);
    }

    private void forceStop(AccessibilityNodeInfo root) {
        AccessibilityNodeInfo button = NodeFinder.findExact(root, texts.forceStop);
        if (button == null) {
            if (!lookFurther(root)) {
                logScreen(root);
                stopResult = getString(R.string.report_no_stop_button);
                afterStop();
            }
            return;
        }
        switch (NodeFinder.click(button, texts.forbidden, texts.forceStop)) {
            case DONE:
                enter(Step.WAIT_CONFIRM);
                break;
            case DISABLED:
                // Le Impostazioni spengono questo tasto proprio quando l'app e' gia' ferma.
                stopResult = getString(R.string.report_already_stopped);
                afterStop();
                break;
            case FORBIDDEN:
                abort(getString(R.string.report_refused), "schermata non riconosciuta");
                break;
            default:
                if (timedOut()) {
                    stopResult = getString(R.string.report_no_stop_button);
                    afterStop();
                }
                break;
        }
    }

    private void waitConfirm(AccessibilityNodeInfo root) {
        // Se per qualche motivo l'app risulta gia' ferma, non c'e' piu' niente da confermare.
        if (isStopped(job.packageName)) {
            stopResult = getString(R.string.report_stopped);
            afterStop();
            return;
        }
        if (!NodeFinder.contains(root, texts.forceStopTitle)) {
            if (timedOut()) {
                logScreen(root);
                stopResult = getString(R.string.report_no_confirm);
                afterStop();
            }
            return;
        }
        AccessibilityNodeInfo confirm = NodeFinder.findExact(root, texts.ok);
        switch (NodeFinder.click(confirm, texts.forbidden, texts.ok)) {
            case DONE:
                enter(Step.WAIT_STOPPED);
                break;
            case FORBIDDEN:
                abort(getString(R.string.report_refused), "conferma non riconosciuta");
                break;
            default:
                if (timedOut()) {
                    logScreen(root);
                    stopResult = getString(R.string.report_no_confirm);
                    afterStop();
                }
                break;
        }
    }

    private void waitStopped(AccessibilityNodeInfo root) {
        if (isStopped(job.packageName)) {
            stopResult = getString(R.string.report_stopped);
            afterStop();
            return;
        }
        if (!timedOut()) {
            return;
        }
        // Ultima prova: se il tasto e' diventato grigio, per le Impostazioni l'app e' ferma.
        AccessibilityNodeInfo button = NodeFinder.findExact(root, texts.forceStop);
        boolean greyed = button != null && !button.isEnabled();
        stopResult = getString(greyed ? R.string.report_stopped : R.string.report_not_stopped);
        afterStop();
    }

    private void openStorage(AccessibilityNodeInfo root) {
        AccessibilityNodeInfo row = NodeFinder.findExact(root, texts.storageAndCache);
        if (row == null) {
            if (!lookFurther(root)) {
                logScreen(root);
                cacheResult = getString(R.string.report_no_storage_row);
                toBatteryOrClose();
            }
            return;
        }
        switch (NodeFinder.click(row, texts.forbidden, texts.storageAndCache)) {
            case DONE:
                enter(Step.WAIT_STORAGE);
                break;
            case FORBIDDEN:
                abort(getString(R.string.report_refused), "voce non riconosciuta");
                break;
            default:
                if (timedOut()) {
                    cacheResult = getString(R.string.report_no_storage_row);
                    toBatteryOrClose();
                }
                break;
        }
    }

    private void waitStorage(AccessibilityNodeInfo root) {
        if (NodeFinder.contains(root, texts.clearCache)) {
            enter(Step.CLEAR_CACHE);
            return;
        }
        if (timedOut()) {
            logScreen(root);
            cacheResult = getString(R.string.report_no_cache_button);
            toBatteryOrClose();
        }
    }

    private void clearCache(AccessibilityNodeInfo root) {
        AccessibilityNodeInfo button = NodeFinder.findExact(root, texts.clearCache);
        if (button == null) {
            if (timedOut()) {
                logScreen(root);
                cacheResult = getString(R.string.report_no_cache_button);
                toBatteryOrClose();
            }
            return;
        }
        if (!button.isEnabled()) {
            // Finche' Android non ha finito di calcolare gli ingombri il tasto resta spento e
            // le righe lo dicono: non e' un errore, e' solo presto. Si concede comunque un
            // momento prima di concludere, perche' all'apertura della pagina il conto puo'
            // non essere ancora nemmeno cominciato.
            boolean computing = NodeFinder.contains(root, texts.computing);
            boolean settled = System.currentTimeMillis() - stepStart > SIZE_SETTLE_MS;
            if ((computing || !settled) && !timedOut()) {
                return;
            }
            if (computing) {
                // Il conto non e' mai finito: il tasto e' spento, ma non si puo' dire che la
                // cache fosse vuota, e dirlo sarebbe peggio che ammettere di non saperlo.
                logScreen(root);
                cacheResult = getString(R.string.report_no_cache_button);
            } else {
                cacheResult = getString(R.string.report_cache_empty);
            }
            toBatteryOrClose();
            return;
        }
        switch (NodeFinder.click(button, texts.forbidden, texts.clearCache)) {
            case DONE:
                enter(Step.WAIT_CACHE);
                break;
            case DISABLED:
                cacheResult = getString(R.string.report_cache_empty);
                toBatteryOrClose();
                break;
            case FORBIDDEN:
                abort(getString(R.string.report_refused), "tasto della cache non riconosciuto");
                break;
            default:
                if (timedOut()) {
                    cacheResult = getString(R.string.report_no_cache_button);
                    toBatteryOrClose();
                }
                break;
        }
    }

    private void waitCache(AccessibilityNodeInfo root) {
        AccessibilityNodeInfo button = NodeFinder.findExact(root, texts.clearCache);
        if (button != null && !button.isEnabled()) {
            // Le Impostazioni spengono il tasto appena la cache e' stata svuotata.
            cacheResult = getString(R.string.report_cache_cleared);
            toBatteryOrClose();
            return;
        }
        if (timedOut()) {
            cacheResult = getString(R.string.report_cache_unconfirmed);
            toBatteryOrClose();
        }
    }

    /**
     * Apre la pagina della batteria dell'app. Se il testo dell'interruttore non si e' potuto
     * leggere, o se a rispondere all'azione non sono le Impostazioni, il passo fallisce senza
     * aprire niente: meglio dirlo che finire su una pagina sconosciuta.
     */
    private void startBattery() {
        if (texts.backgroundUsage == null || !openBatteryDetails(job.packageName)) {
            batteryResult = getString(R.string.report_battery_unavailable);
            closeApp();
            return;
        }
        enter(Step.WAIT_BATTERY_PAGE);
    }

    /**
     * Si aspetta di vedere sia il nome dell'app sia l'interruttore. Il solo nome non basta:
     * c'e' anche nella pagina dell'archiviazione o di dettaglio da cui si arriva, ancora a
     * schermo mentre la nuova si apre, mentre l'interruttore c'e' solo qui.
     */
    private void waitBatteryPage(AccessibilityNodeInfo root) {
        if (NodeFinder.contains(root, job.label)
                && NodeFinder.contains(root, texts.backgroundUsage)) {
            enter(Step.BACKGROUND_SWITCH);
            return;
        }
        if (timedOut()) {
            logScreen(root);
            batteryResult = getString(R.string.report_no_battery_page);
            closeApp();
        }
    }

    private void backgroundSwitch(AccessibilityNodeInfo root) {
        NodeFinder.Toggle toggle =
                NodeFinder.toggleFor(root, texts.backgroundUsage, texts.forbidden);
        if (toggle.forbidden) {
            abort(getString(R.string.report_refused),
                    "interruttore della batteria non riconosciuto");
            return;
        }
        // refresh() perche' lo stato va letto adesso, non com'era quando il nodo e' stato letto.
        if (toggle.node == null || !toggle.node.refresh()) {
            if (timedOut()) {
                logScreen(root);
                batteryResult = getString(R.string.report_no_background_switch);
                closeApp();
            }
            return;
        }
        if (!toggle.node.isChecked()) {
            if (System.currentTimeMillis() - stepStart < SWITCH_SETTLE_MS) {
                return;
            }
            batteryResult = getString(R.string.report_background_already_off);
            closeApp();
            return;
        }
        switch (NodeFinder.click(toggle.node, texts.forbidden, texts.backgroundUsage)) {
            case DONE:
                enter(Step.WAIT_BACKGROUND_OFF);
                break;
            case DISABLED:
                batteryResult = getString(R.string.report_background_locked);
                closeApp();
                break;
            case FORBIDDEN:
                abort(getString(R.string.report_refused),
                        "interruttore della batteria non riconosciuto");
                break;
            default:
                if (timedOut()) {
                    logScreen(root);
                    batteryResult = getString(R.string.report_no_background_switch);
                    closeApp();
                }
                break;
        }
    }

    /**
     * L'interruttore deve risultare spento, e Android non deve piu' tenere l'app fra quelle
     * «Senza limitazioni»: la seconda prova non dipende da come la pagina disegna lo stato.
     */
    private void waitBackgroundOff(AccessibilityNodeInfo root) {
        NodeFinder.Toggle toggle =
                NodeFinder.toggleFor(root, texts.backgroundUsage, texts.forbidden);
        boolean off = toggle.node != null && toggle.node.refresh() && !toggle.node.isChecked();
        if (off && !isUnrestricted(job.packageName)) {
            batteryResult = getString(R.string.report_background_off);
            closeApp();
            return;
        }
        if (timedOut()) {
            logScreen(root);
            batteryResult = getString(R.string.report_background_not_off);
            closeApp();
        }
    }

    /** Finita l'interruzione si passa alla cache, se era stata chiesta anche quella. */
    private void afterStop() {
        scrolls = 0;
        if (cachePending()) {
            enter(Step.OPEN_STORAGE);
        } else {
            toBatteryOrClose();
        }
    }

    /** Finita la cache, o se non c'era, si passa alla batteria, se era stata chiesta. */
    private void toBatteryOrClose() {
        if (batteryPending()) {
            startBattery();
        } else {
            closeApp();
        }
    }

    /**
     * Fa scorrere la pagina per cercare una voce non ancora visibile. Restituisce false
     * quando non c'e' piu' modo di cercare: niente altro da scorrere, o tempo scaduto.
     */
    private boolean lookFurther(AccessibilityNodeInfo root) {
        if (scrolls < MAX_SCROLLS && NodeFinder.scrollForward(root)) {
            scrolls++;
            return true;
        }
        return !timedOut();
    }

    /** Chiude l'app in corso attribuendo lo stesso motivo a cio' che non era ancora riuscito. */
    private void giveUpApp(String reason) {
        if (stopPending()) {
            stopResult = reason;
        }
        if (cachePending()) {
            cacheResult = reason;
        }
        if (batteryPending()) {
            batteryResult = reason;
        }
        closeApp();
    }

    /** Scrive com'e' andata l'app in corso e passa alla successiva, o alla chiusura. */
    private void closeApp() {
        recordOutcome();
        index++;
        if (index >= queue.size()) {
            finish(null, true);
        } else {
            enter(Step.GAP);
        }
    }

    /**
     * Ferma tutto. Si usa quando la schermata non e' quella attesa — e allora non lo sarebbe
     * nemmeno per le app successive — oppure quando l'utente e' passato ad altro. Il
     * riepilogo dice su quale app ci si e' fermati e perche': le app non trattate sono quelle
     * che vengono dopo nell'elenco, e non serve ripeterle una per una.
     */
    private void abort(String cause, String why) {
        Log.w(MainActivity.TAG, "mi fermo su " + job.label + ": " + why);
        // Se se n'e' andato lui, non lo si riporta qui a forza: il riepilogo lo trovera' alla
        // prossima apertura dell'app.
        finish(getString(R.string.report_abort_at, job.label, cause), false);
    }

    private void recordOutcome() {
        StringBuilder detail = new StringBuilder();
        for (String result : new String[] { stopResult, cacheResult, batteryResult }) {
            if (result == null) {
                continue;
            }
            if (detail.length() > 0) {
                detail.append(", ");
            }
            detail.append(result);
        }
        if (detail.length() == 0) {
            detail.append(getString(R.string.report_not_run));
        }
        Log.i(MainActivity.TAG, job.label + ": " + detail);
        boolean ok = (!job.stop || succeeded(stopResult))
                && (!job.cache || succeeded(cacheResult))
                && (!job.battery || succeeded(batteryResult));
        outcomes.add(new NukeQueue.Outcome(job.label, detail.toString(), ok));
    }

    /** Vero per gli esiti che non hanno bisogno di spiegazioni: e' andata come doveva. */
    private boolean succeeded(String result) {
        return result != null && (result.equals(getString(R.string.report_stopped))
                || result.equals(getString(R.string.report_already_stopped))
                || result.equals(getString(R.string.report_cache_cleared))
                || result.equals(getString(R.string.report_cache_empty))
                || result.equals(getString(R.string.report_background_off))
                || result.equals(getString(R.string.report_background_already_off)));
    }

    /** cause e' null se la sequenza e' arrivata in fondo, altrimenti dice perche' no. */
    private void finish(String cause, boolean comeBack) {
        handler.removeCallbacks(tick);
        step = Step.IDLE;
        job = null;
        NukeQueue.setReport(new NukeQueue.Report(new ArrayList<>(outcomes), cause));
        Log.i(MainActivity.TAG, "sequenza conclusa su " + outcomes.size() + " app"
                + (cause != null ? ", interrotta" : ""));
        if (!comeBack) {
            return;
        }
        // Due passi indietro per non lasciare aperta una pagina delle Impostazioni a caso,
        // poi si torna in Cacheinator, che mostrera' il riepilogo.
        handler.postDelayed(back, 300L);
        handler.postDelayed(back, 800L);
        handler.postDelayed(reopen, 1_300L);
    }

    private void stop(String reason) {
        if (step != Step.IDLE) {
            Log.w(MainActivity.TAG, "sequenza fermata: " + reason);
            // Chi riaprira' Cacheinator deve sapere che la sequenza non e' arrivata in fondo:
            // senza riepilogo, non troverebbe nessuna spiegazione.
            NukeQueue.setReport(new NukeQueue.Report(new ArrayList<>(outcomes),
                    getString(R.string.report_cause_service)));
        }
        handler.removeCallbacks(tick);
        handler.removeCallbacks(back);
        handler.removeCallbacks(reopen);
        step = Step.IDLE;
        job = null;
    }

    /**
     * Apre direttamente la pagina di quella app nelle Impostazioni. Non si passa per l'elenco
     * delle app: cosi' non c'e' nessuna riga da cercare e nessun modo di finire sull'app
     * sbagliata. Un servizio di accessibilita' puo' aprire schermate anche senza essere in
     * primo piano; le altre due opzioni azzerano la pila delle Impostazioni, perche' una
     * sequenza lunga non lasci dietro di se' decine di pagine aperte.
     */
    private void openDetails(String packageName) {
        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", packageName, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TASK
                        | Intent.FLAG_ACTIVITY_NO_ANIMATION));
    }

    /**
     * Apre la pagina della batteria di quella app, con le stesse opzioni di openDetails().
     * Restituisce false, senza aprire niente, se a rispondere non sono le Impostazioni o se
     * Android rifiuta di aprirla.
     */
    private boolean openBatteryDetails(String packageName) {
        Intent intent = new Intent(ACTION_BATTERY_DETAILS,
                Uri.fromParts("package", packageName, null));
        ResolveInfo handler = getPackageManager().resolveActivity(intent, 0);
        if (handler == null || handler.activityInfo == null
                || !texts.settingsPackage.equals(handler.activityInfo.packageName)) {
            Log.w(MainActivity.TAG, "la pagina della batteria non la apre nessuno, o non le "
                    + "Impostazioni: " + (handler != null ? handler.activityInfo : null));
            return false;
        }
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_CLEAR_TASK
                    | Intent.FLAG_ACTIVITY_NO_ANIMATION));
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            Log.w(MainActivity.TAG, "pagina della batteria non apribile", e);
            return false;
        }
    }

    /** Vero se Android tiene l'app fra quelle «Senza limitazioni» per la batteria. */
    private boolean isUnrestricted(String packageName) {
        PowerManager power = getSystemService(PowerManager.class);
        return power != null && power.isIgnoringBatteryOptimizations(packageName);
    }

    /**
     * Vero se in primo piano ci sono le Impostazioni, oppure Cacheinator quando withSelf e'
     * vero. Le azioni di fine sequenza partono qualche istante dopo, e nel frattempo l'utente
     * puo' aver aperto un'altra app: li' non vanno fatte.
     */
    private boolean inFront(boolean withSelf) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        CharSequence front = root != null ? root.getPackageName() : null;
        boolean ours = front != null
                && ((texts != null && texts.settingsPackage.contentEquals(front))
                || (withSelf && getPackageName().contentEquals(front)));
        if (!ours) {
            Log.i(MainActivity.TAG, "azione di fine sequenza saltata: in primo piano " + front);
        }
        return ours;
    }

    /** Vero se Android considera gia' fermo quel pacchetto. */
    private boolean isStopped(String packageName) {
        try {
            return getPackageManager().isPackageStopped(packageName);
        } catch (PackageManager.NameNotFoundException e) {
            Log.w(MainActivity.TAG, "pacchetto non piu' installato: " + packageName, e);
            return false;
        }
    }

    /**
     * Scrive nel registro cosa c'era davvero a schermo. Serve quando qualcosa non si trova:
     * senza, un testo diverso da quello atteso e una pagina che non si e' aperta sarebbero
     * indistinguibili, e il collaudo andrebbe rifatto da capo per saperlo.
     */
    private void logScreen(AccessibilityNodeInfo root) {
        Log.i(MainActivity.TAG, "a schermo nel passo " + step + ": "
                + NodeFinder.collectTexts(root));
    }

    private boolean stopPending() {
        return job.stop && stopResult == null;
    }

    private boolean cachePending() {
        return job.cache && cacheResult == null;
    }

    private boolean batteryPending() {
        return job.battery && batteryResult == null;
    }

    private boolean timedOut() {
        return System.currentTimeMillis() - stepStart > STEP_TIMEOUT_MS;
    }

    private void enter(Step next) {
        step = next;
        stepStart = System.currentTimeMillis();
    }
}
