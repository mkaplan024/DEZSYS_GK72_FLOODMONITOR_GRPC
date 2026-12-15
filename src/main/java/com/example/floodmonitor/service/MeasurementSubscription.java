package com.example.floodmonitor.service;

import com.example.floodmonitor.model.Measurement;
import com.example.floodmonitor.model.WarningLevel;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

// ein Abo für neue Messungen einer Station
public class MeasurementSubscription {

    // so viele Messungen werden höchstens zwischengespeichert
    public static final int MAX_QUEUE_SIZE = 100;

    private final String stationId;
    private final WarningLevel warningLevel; // null = alle Warnstufen
    private final BlockingQueue<Measurement> queue = new ArrayBlockingQueue<>(MAX_QUEUE_SIZE);

    // wird true, wenn der Client zu langsam ist und die Warteschlange voll war
    private volatile boolean overflow = false;

    public MeasurementSubscription(String stationId, WarningLevel warningLevel) {
        this.stationId = stationId;
        this.warningLevel = warningLevel;
    }

    // passt die Messung zu diesem Abo?
    public boolean matches(Measurement measurement) {
        if (!measurement.getStationId().equals(stationId)) {
            return false;
        }
        if (warningLevel != null && measurement.getWarningLevel() != warningLevel) {
            return false;
        }
        return true;
    }

    // Messung in die Warteschlange legen, wenn kein Platz mehr ist -> overflow
    public void offer(Measurement measurement) {
        if (!queue.offer(measurement)) {
            overflow = true;
        }
    }

    // nächste Messung holen, wartet höchstens timeoutMillis, sonst null
    public Measurement poll(long timeoutMillis) throws InterruptedException {
        return queue.poll(timeoutMillis, TimeUnit.MILLISECONDS);
    }

    public boolean isOverflow() {
        return overflow;
    }

    public String getStationId() {
        return stationId;
    }

    public WarningLevel getWarningLevel() {
        return warningLevel;
    }
}