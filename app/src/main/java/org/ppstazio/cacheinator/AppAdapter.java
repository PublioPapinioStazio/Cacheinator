package org.ppstazio.cacheinator;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/**
 * Disegna le righe dell'elenco: a sinistra l'icona e il nome dell'app, a destra le due
 * spunte. Le spunte scrivono subito in {@link Selections}, cosi' la scelta e' gia' salvata
 * anche se l'app viene chiusa senza premere niente.
 *
 * Mentre «Interrompi» e' spuntata, «Svuota cache» e' spuntata e spenta: la regola che le lega
 * sta in Selections, qui la si mostra.
 */
final class AppAdapter extends RecyclerView.Adapter<AppAdapter.AppHolder> {

    private final List<UserApp> apps = new ArrayList<>();
    private final Selections selections;

    AppAdapter(Selections selections) {
        this.selections = selections;
    }

    /** Sostituisce l'intero contenuto: l'elenco si rilegge tutto insieme, non per righe. */
    void setApps(List<UserApp> newApps) {
        apps.clear();
        apps.addAll(newApps);
        notifyDataSetChanged();
    }

    /** Le app mostrate, nell'ordine in cui compaiono: e' l'ordine della sequenza. */
    List<UserApp> apps() {
        return apps;
    }

    @NonNull
    @Override
    public AppHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View row = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.row_app, parent, false);
        return new AppHolder(row);
    }

    @Override
    public void onBindViewHolder(@NonNull AppHolder holder, int position) {
        holder.bind(apps.get(position));
    }

    @Override
    public int getItemCount() {
        return apps.size();
    }

    final class AppHolder extends RecyclerView.ViewHolder {

        private final ImageView icon;
        private final TextView name;
        private final CheckBox stop;
        private final CheckBox cache;

        AppHolder(View row) {
            super(row);
            icon = row.findViewById(R.id.app_icon);
            name = row.findViewById(R.id.app_name);
            stop = row.findViewById(R.id.app_stop);
            cache = row.findViewById(R.id.app_cache);
        }

        void bind(final UserApp app) {
            icon.setImageDrawable(app.icon);
            name.setText(app.label);
            // Le righe si riciclano: rimettere lo stato con l'ascoltatore ancora attaccato
            // farebbe salvare la spunta a nome dell'app che prima occupava questa riga.
            stop.setOnCheckedChangeListener(null);
            stop.setChecked(selections.isStopSelected(app.packageName));
            stop.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton button, boolean checked) {
                    selections.setStopSelected(app.packageName, checked);
                    // La cache segue subito, senza ridisegnare l'elenco.
                    showCache(app);
                }
            });
            showCache(app);
        }

        /**
         * Rimette la spunta della cache com'e' salvata, spenta se l'app e' da interrompere.
         * L'ascoltatore si stacca per lo stesso motivo di bind(), e perche' rimettere lo stato
         * non e' una scelta dell'utente da salvare.
         */
        private void showCache(final UserApp app) {
            cache.setOnCheckedChangeListener(null);
            cache.setChecked(selections.isCacheSelected(app.packageName));
            cache.setEnabled(!selections.isStopSelected(app.packageName));
            cache.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton button, boolean checked) {
                    selections.setCacheSelected(app.packageName, checked);
                }
            });
        }
    }
}
