package org.ppstazio.cacheinator;

import java.util.ArrayList;
import java.util.List;

/**
 * Il punto d'incontro fra la schermata e il servizio di accessibilita'.
 *
 * Un servizio di accessibilita' non puo' esporre un canale di comunicazione proprio, perche'
 * Android dichiara final il metodo con cui lo si collegherebbe. Schermata e servizio pero'
 * vivono nello stesso processo e sullo stesso thread, quindi si parlano attraverso questo
 * stato condiviso, come gia' si fa in CarrierSwitcher.
 *
 * Il riferimento al servizio lo mette il servizio stesso quando Android lo collega e lo
 * toglie quando lo scollega. E' l'unico modo di sapere che e' davvero vivo: su certe ROM
 * l'interruttore nelle Impostazioni resta acceso anche dopo che il servizio e' stato ucciso.
 * Toglierlo serve anche a non trattenere il servizio in memoria.
 */
final class NukeQueue {

    /**
     * Una app da trattare e cosa farle. battery vuol dire spegnere «Consenti l'utilizzo in
     * background» nella sua pagina della batteria, se e' acceso: lo decide la schermata, e
     * per ora solo per Instagram.
     */
    static final class Job {
        final String packageName;
        final String label;
        final boolean stop;
        final boolean cache;
        final boolean battery;

        Job(String packageName, String label, boolean stop, boolean cache, boolean battery) {
            this.packageName = packageName;
            this.label = label;
            this.stop = stop;
            this.cache = cache;
            this.battery = battery;
        }
    }

    /**
     * Com'e' andata per una app, gia' pronta per essere mostrata nel riepilogo. ok e' vero
     * quando tutto cio' che era chiesto e' riuscito: il riepilogo mostra solo le altre.
     */
    static final class Outcome {
        final String label;
        final String detail;
        final boolean ok;

        Outcome(String label, String detail, boolean ok) {
            this.label = label;
            this.detail = detail;
            this.ok = ok;
        }
    }

    /**
     * Il riepilogo di una sequenza intera. cause spiega perche' la sequenza si e' fermata
     * prima della fine, ed e' null se e' arrivata in fondo.
     */
    static final class Report {
        final List<Outcome> outcomes;
        final String cause;

        Report(List<Outcome> outcomes, String cause) {
            this.outcomes = outcomes;
            this.cause = cause;
        }
    }

    private static NukeService service;
    private static List<Job> pending;
    private static Report report;

    private NukeQueue() { }

    static synchronized void setService(NukeService connected) {
        service = connected;
    }

    /** Il servizio collegato, oppure null se Android non lo sta tenendo in vita. */
    static synchronized NukeService service() {
        return service;
    }

    static synchronized void submit(List<Job> jobs) {
        pending = new ArrayList<>(jobs);
        report = null;
    }

    static synchronized List<Job> takePending() {
        List<Job> jobs = pending;
        pending = null;
        return jobs != null ? jobs : new ArrayList<Job>();
    }

    static synchronized void setReport(Report done) {
        report = done;
    }

    /** Il riepilogo si legge una volta sola: la schermata lo mostra e lo consuma. */
    static synchronized Report takeReport() {
        Report done = report;
        report = null;
        return done;
    }
}
