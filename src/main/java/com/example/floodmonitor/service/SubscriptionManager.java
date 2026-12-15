package com.example.floodmonitor.service;

import com.example.floodmonitor.model.Measurement;
import com.example.floodmonitor.model.WarningLevel;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

// verwaltet alle aktiven Abos
@Service
public class SubscriptionManager {

    // CopyOnWriteArrayList, weil Simulation und gRPC-Anfragen gleichzeitig darauf zugreifen
    private final List<MeasurementSubscription> subscriptions = new CopyOnWriteArrayList<>();

    public MeasurementSubscription subscribe(String stationId, WarningLevel warningLevel) {
        MeasurementSubscription subscription = new MeasurementSubscription(stationId, warningLevel);
        subscriptions.add(subscription);
        return subscription;
    }

    public void unsubscribe(MeasurementSubscription subscription) {
        subscriptions.remove(subscription);
    }

    // neue Messung an alle passenden Abos weitergeben
    public void publish(Measurement measurement) {
        for (MeasurementSubscription subscription : subscriptions) {
            if (subscription.matches(measurement)) {
                subscription.offer(measurement);
            }
        }
    }

    public int getSubscriptionCount() {
        return subscriptions.size();
    }
}