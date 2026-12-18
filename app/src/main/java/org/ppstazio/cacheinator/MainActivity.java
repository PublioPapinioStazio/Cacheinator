package org.ppstazio.cacheinator;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.view.View;
import android.view.accessibility.AccessibilityManager;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.core.graphics.Insets;
import androidx.core.view.OnApplyWindowInsetsListener;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.snackbar.Snackbar;

import java.util.ArrayList;
import java.util.List;

/**
 * L'unica schermata: in cima lo stato del servizio di accessibilita', in mezzo l'elenco delle
 * app con le due spunte, in fondo i due tasti che avviano la sequenza: uno per tutte le app
 * spuntate, l'altro per le sole app da interrompere.
 *
 * Si ricalcola a ogni ritorno in primo piano, perche' il servizio si accende fuori di qui,
 * nelle Impostazioni, e perche' nel frattempo possono essere state installate o disinstallate
 * delle app. E' anche il momento in cui si mostra il riepilogo lasciato dal servizio.
 */
public class MainActivity extends AppCompatActivity {

    static final String TAG = "Cacheinator";

    /**
     * Quanto resta a schermo «Completato con successo» prima di sparire da solo. Un Toast non
     * va oltre i 3,5 secondi, per questo il messaggio e' una Snackbar.
     */
    private static final int SUCCESS_MS = 5_000;

    /**
     * L'unica app per cui la sequenza controlla anche la batteria. Ogni suo aggiornamento dal
     * Play Store riaccende da solo «Consenti l'utilizzo in background», a volte persino
     * «Senza limitazioni»: quando ha una spunta qualsiasi, il servizio lo rispegne. Le altre
     * app non lo fanno, e la loro batteria resta come l'ha decisa l'utente.
     */
    private static final String INSTAGRAM = "com.instagram.android";

    private final AppLoader loader = new AppLoader();

    private Selections selections;
    private AppAdapter adapter;
    private TextView serviceStatus;
    private Button serviceEnable;
    private TextView listMessage;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        setSupportActionBar((Toolbar) findViewById(R.id.toolbar));
        applySystemBarInsets();

        selections = new Selections(this);
        serviceStatus = findViewById(R.id.service_status);
        serviceEnable = findViewById(R.id.service_enable);
        listMessage = findViewById(R.id.list_message);
        listMessage.setText(R.string.loading);

        adapter = new AppAdapter(selections);
        RecyclerView list = findViewById(R.id.app_list);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(adapter);

        serviceEnable.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                // Android non offre un modo pubblico di aprire la scheda del singolo
                // servizio: si apre l'elenco, e cosa cercarci lo dice il messaggio.
                openSettings(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            }
        });

        findViewById(R.id.nuke).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                nuke(false);
            }
        });

        findViewById(R.id.stop_only).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                nuke(true);
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        showServiceState();
        loader.load(this, new AppLoader.Callback() {
            @Override
            public void onLoaded(List<UserApp> apps) {
                if (isDestroyed()) {
                    return;
                }
                adapter.setApps(apps);
                if (apps.isEmpty()) {
                    listMessage.setText(R.string.no_apps);
                    listMessage.setVisibility(View.VISIBLE);
                } else {
                    listMessage.setVisibility(View.GONE);
                }
            }
        });
        showReport();
    }

    @Override
    protected void onDestroy() {
        loader.shutdown();
        super.onDestroy();
    }

    /**
     * Gli stati sono tre e non due: su certe ROM l'interruttore nelle Impostazioni resta
     * acceso anche dopo che il sistema ha ucciso il servizio, e l'unico rimedio e' spegnerlo
     * e riaccenderlo. Il solo modo di accorgersene e' chiedere al servizio stesso se e' vivo.
     */
    private void showServiceState() {
        boolean enabled = isServiceEnabled();
        boolean alive = NukeQueue.service() != null;
        int message;
        if (enabled && alive) {
            message = R.string.service_on;
        } else if (enabled) {
            message = R.string.service_dead;
        } else {
            message = R.string.service_off;
        }
        serviceStatus.setText(message);
        serviceEnable.setVisibility(enabled && alive ? View.GONE : View.VISIBLE);
    }

    private boolean isServiceEnabled() {
        AccessibilityManager manager = getSystemService(AccessibilityManager.class);
        if (manager == null) {
            return false;
        }
        ComponentName self = new ComponentName(this, NukeService.class);
        for (AccessibilityServiceInfo info : manager.getEnabledAccessibilityServiceList(
                AccessibilityServiceInfo.FEEDBACK_ALL_MASK)) {
            ServiceInfo declared = info.getResolveInfo().serviceInfo;
            if (self.getPackageName().equals(declared.packageName)
                    && self.getClassName().equals(declared.name)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Prepara la coda e la consegna al servizio. L'ordine e' quello dell'elenco a schermo, e
     * per ogni app sara' il servizio a fare prima l'interruzione, poi la cache, poi la batteria.
     *
     * Con stopOnly entrano in coda solo le app da interrompere, e per quelle si svuota sempre
     * anche la cache, che «Interrompi» porta con se' (vedi Selections); le app con la sola
     * cache restano fuori. Fa eccezione
     * Instagram: con una spunta qualsiasi entra comunque, almeno per la batteria.
     */
    private void nuke(boolean stopOnly) {
        List<NukeQueue.Job> jobs = new ArrayList<>();
        for (UserApp app : adapter.apps()) {
            boolean stop = selections.isStopSelected(app.packageName);
            boolean cache = selections.isCacheSelected(app.packageName);
            boolean battery = INSTAGRAM.equals(app.packageName) && (stop || cache);
            if (stop || (cache && !stopOnly) || battery) {
                jobs.add(new NukeQueue.Job(app.packageName, app.label, stop,
                        cache && (stop || !stopOnly), battery));
            }
        }
        if (jobs.isEmpty()) {
            toast(getString(stopOnly ? R.string.msg_nothing_to_stop
                    : R.string.msg_nothing_selected));
            return;
        }
        NukeService service = NukeQueue.service();
        if (service == null) {
            explain(R.string.msg_service_off);
            return;
        }
        if (service.isRunning()) {
            toast(getString(R.string.msg_busy));
            return;
        }
        // I testi dei tasti si verificano qui, prima di partire: se non si riescono a leggere
        // e' meglio dirlo subito, invece di far cominciare una sequenza che non puo' premere
        // niente.
        if (SettingsText.read(this) == null) {
            explain(R.string.msg_texts_unavailable);
            return;
        }
        NukeQueue.submit(jobs);
        service.start();
    }

    /**
     * Mostra il riepilogo lasciato dal servizio, una volta sola. Se e' andato tutto bene basta
     * dirlo, con un messaggio che sparisce da solo; altrimenti una finestra spiega perche' la
     * sequenza si e' fermata e quali app non sono riuscite, tralasciando quelle andate bene.
     */
    private void showReport() {
        NukeQueue.Report report = NukeQueue.takeReport();
        if (report == null) {
            return;
        }
        StringBuilder text = new StringBuilder();
        if (report.cause != null) {
            text.append(report.cause);
        }
        for (NukeQueue.Outcome outcome : report.outcomes) {
            if (outcome.ok) {
                continue;
            }
            if (text.length() > 0) {
                text.append('\n');
            }
            text.append(getString(R.string.report_line, outcome.label, outcome.detail));
        }
        if (text.length() == 0) {
            // Agganciato ai tasti in fondo, cosi' compare sopra di essi invece di coprirli.
            Snackbar.make(findViewById(R.id.root), R.string.report_success, SUCCESS_MS)
                    .setAnchorView(R.id.buttons)
                    .show();
            return;
        }
        int title = R.string.report_title;
        if (report.cause != null) {
            title = R.string.report_title_aborted;
        }
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(text)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private void explain(int message) {
        new AlertDialog.Builder(this)
                .setMessage(message)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    /** Apre una schermata delle Impostazioni; false se su questo telefono non esiste. */
    private boolean openSettings(Intent intent) {
        try {
            startActivity(intent);
            return true;
        } catch (ActivityNotFoundException e) {
            Log.w(TAG, "schermata delle impostazioni non disponibile: " + intent.getAction(), e);
            return false;
        }
    }

    /**
     * Scosta la radice del layout di quanto occupano le barre di sistema. Da Android 15 le
     * app disegnano per forza sotto le barre, e senza questo l'intestazione finirebbe dietro
     * la barra di stato e i tasti in fondo sotto quella di navigazione. Le misure le da' il
     * sistema: non ce n'e' nessuna scritta a mano nel codice.
     */
    private void applySystemBarInsets() {
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root),
                new OnApplyWindowInsetsListener() {
                    @Override
                    public WindowInsetsCompat onApplyWindowInsets(View view,
                                                                  WindowInsetsCompat insets) {
                        Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                                | WindowInsetsCompat.Type.displayCutout());
                        view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                        return insets;
                    }
                });
    }
}
