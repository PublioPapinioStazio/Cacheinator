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
            cache.setOnCheckedChangeListener(null);
            stop.setChecked(selections.isStopSelected(app.packageName));
            cache.setChecked(selections.isCacheSelected(app.packageName));
            stop.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton button, boolean checked) {
                    selections.setStopSelected(app.packageName, checked);
                }
            });
            cache.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton button, boolean checked) {
                    selections.setCacheSelected(app.packageName, checked);
                }
            });
        }
    }
}
