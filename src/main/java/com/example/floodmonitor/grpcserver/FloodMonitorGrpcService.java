package com.example.floodmonitor.grpcserver;

import com.example.floodmonitor.grpc.FloodMonitorServiceGrpc;
import com.example.floodmonitor.grpc.GetLatestMeasurementRequest;
import com.example.floodmonitor.grpc.GetStationRequest;
import com.example.floodmonitor.grpc.ListAlertsRequest;
import com.example.floodmonitor.grpc.ListAlertsResponse;
import com.example.floodmonitor.grpc.ListMeasurementsRequest;
import com.example.floodmonitor.grpc.ListMeasurementsResponse;
import com.example.floodmonitor.grpc.ListStationsRequest;
import com.example.floodmonitor.grpc.ListStationsResponse;
import com.example.floodmonitor.grpc.Measurement;
import com.example.floodmonitor.grpc.Station;
import com.example.floodmonitor.grpc.SubscribeMeasurementsRequest;
import com.example.floodmonitor.service.MeasurementSubscription;
import com.example.floodmonitor.service.StationService;
import com.example.floodmonitor.service.SubscriptionManager;
import io.grpc.Status;
import io.grpc.stub.ServerCallStreamObserver;
import io.grpc.stub.StreamObserver;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

// gRPC-Schnittstelle: nimmt Requests an und ruft den gleichen StationService wie REST auf
@Component
public class FloodMonitorGrpcService extends FloodMonitorServiceGrpc.FloodMonitorServiceImplBase {

    private static final int DEFAULT_LIMIT = 100;          // gleich wie bei REST
    private static final long POLL_TIMEOUT_MILLIS = 500;  // wie oft der Stream prüft, ob abgebrochen wurde

    private final StationService stationService;
    private final SubscriptionManager subscriptionManager;

    public FloodMonitorGrpcService(StationService stationService, SubscriptionManager subscriptionManager) {
        this.stationService = stationService;
        this.subscriptionManager = subscriptionManager;
    }

    // ---------- Unary-Methoden ----------

    @Override
    public void listStations(ListStationsRequest request, StreamObserver<ListStationsResponse> responseObserver) {
        try {
            String river = request.getRiver().isBlank() ? null : request.getRiver();
            // optional: nicht gesetzt = kein Filter, gesetzt = true oder false
            Boolean isActive = request.hasIsActive() ? request.getIsActive() : null;
            com.example.floodmonitor.model.WarningLevel level = GrpcMapper.toDomain(request.getWarningLevel());

            ListStationsResponse.Builder builder = ListStationsResponse.newBuilder();
            for (com.example.floodmonitor.model.Station station : stationService.getStations(river, isActive, level)) {
                builder.addStations(toProtoWithWarningLevel(station));
            }

            responseObserver.onNext(builder.build());
            responseObserver.onCompleted();
        } catch (Exception e) {
            responseObserver.onError(GrpcErrorMapper.toStatus(e));
        }
    }

    @Override
    public void getStation(GetStationRequest request, StreamObserver<Station> responseObserver) {
        try {
            String stationId = requireStationId(request.getStationId());
            Station station = toProtoWithWarningLevel(stationService.getStation(stationId));

            responseObserver.onNext(station);
            responseObserver.onCompleted();
        } catch (Exception e) {
            responseObserver.onError(GrpcErrorMapper.toStatus(e));
        }
    }

    @Override
    public void getLatestMeasurement(GetLatestMeasurementRequest request, StreamObserver<Measurement> responseObserver) {
        try {
            String stationId = requireStationId(request.getStationId());
            com.example.floodmonitor.model.Measurement latest = stationService.getLatestMeasurement(stationId);

            // Station gibt es, aber noch keine Messung (bei REST wäre das 204)
            if (latest == null) {
                throw Status.NOT_FOUND
                        .withDescription("Station " + stationId + " hat noch keine Messung")
                        .asRuntimeException();
            }

            responseObserver.onNext(GrpcMapper.toProto(latest));
            responseObserver.onCompleted();
        } catch (Exception e) {
            responseObserver.onError(GrpcErrorMapper.toStatus(e));
        }
    }

    @Override
    public void listMeasurements(ListMeasurementsRequest request, StreamObserver<ListMeasurementsResponse> responseObserver) {
        try {
            String stationId = requireStationId(request.getStationId());
            Instant from = request.hasFromTime() ? GrpcMapper.toInstant(request.getFromTime()) : null;
            Instant to = request.hasToTime() ? GrpcMapper.toInstant(request.getToTime()) : null;
            int limit = request.hasLimit() ? request.getLimit() : DEFAULT_LIMIT;
            com.example.floodmonitor.model.WarningLevel level = GrpcMapper.toDomain(request.getWarningLevel());

            // prüft selbst: Station vorhanden, from nicht nach to, limit 1-1000
            List<com.example.floodmonitor.model.Measurement> list =
                    stationService.getMeasurements(stationId, from, to, limit, level);

            ListMeasurementsResponse.Builder builder = ListMeasurementsResponse.newBuilder();
            for (com.example.floodmonitor.model.Measurement measurement : list) {
                builder.addMeasurements(GrpcMapper.toProto(measurement));
            }

            responseObserver.onNext(builder.build());
            responseObserver.onCompleted();
        } catch (Exception e) {
            responseObserver.onError(GrpcErrorMapper.toStatus(e));
        }
    }

    @Override
    public void listAlerts(ListAlertsRequest request, StreamObserver<ListAlertsResponse> responseObserver) {
        try {
            String river = request.getRiver().isBlank() ? null : request.getRiver();
            com.example.floodmonitor.model.WarningLevel level = GrpcMapper.toDomain(request.getWarningLevel());

            // Alarme gibt es nur für WARNING und CRITICAL
            if (level != null
                    && level != com.example.floodmonitor.model.WarningLevel.WARNING
                    && level != com.example.floodmonitor.model.WarningLevel.CRITICAL) {
                throw new IllegalArgumentException("Filter fuer Alarme nur mit WARNING oder CRITICAL moeglich");
            }

            ListAlertsResponse.Builder builder = ListAlertsResponse.newBuilder();
            for (com.example.floodmonitor.model.Measurement measurement : stationService.getAlerts(level, river)) {
                builder.addAlerts(GrpcMapper.toProto(measurement));
            }

            responseObserver.onNext(builder.build());
            responseObserver.onCompleted();
        } catch (Exception e) {
            responseObserver.onError(GrpcErrorMapper.toStatus(e));
        }
    }

    // ---------- Server-Streaming ----------

    @Override
    public void subscribeMeasurements(SubscribeMeasurementsRequest request, StreamObserver<Measurement> responseObserver) {
        ServerCallStreamObserver<Measurement> observer = (ServerCallStreamObserver<Measurement>) responseObserver;

        // 1. zuerst alles prüfen, erst dann anmelden
        final MeasurementSubscription subscription;
        try {
            String stationId = requireStationId(request.getStationId());
            stationService.getStation(stationId); // NOT_FOUND, wenn es die Station nicht gibt
            com.example.floodmonitor.model.WarningLevel level = GrpcMapper.toDomain(request.getWarningLevel());
            subscription = subscriptionManager.subscribe(stationId, level);
        } catch (Exception e) {
            observer.onError(GrpcErrorMapper.toStatus(e));
            return;
        }

        System.out.println("Neues Abo fuer " + subscription.getStationId()
                + " (aktive Abos: " + subscriptionManager.getSubscriptionCount() + ")");

        // 2. bei Abbruch oder Deadline vom Client sofort abmelden
        observer.setOnCancelHandler(() -> subscriptionManager.unsubscribe(subscription));

        // 3. eigener Thread schickt die Messungen, nur dieser Thread benutzt den Observer
        Thread thread = new Thread(() -> sendMeasurements(subscription, observer),
                "abo-" + subscription.getStationId());
        thread.setDaemon(true);
        thread.start();
    }

    private void sendMeasurements(MeasurementSubscription subscription, ServerCallStreamObserver<Measurement> observer) {
        try {
            while (!observer.isCancelled()) {
                // Client liest zu langsam -> Puffer voll -> Stream mit Fehler beenden
                if (subscription.isOverflow()) {
                    observer.onError(Status.RESOURCE_EXHAUSTED
                            .withDescription("Client liest zu langsam, Puffer ist voll")
                            .asRuntimeException());
                    return; // nach onError nichts mehr senden
                }

                com.example.floodmonitor.model.Measurement measurement = subscription.poll(POLL_TIMEOUT_MILLIS);
                if (measurement != null && !observer.isCancelled()) {
                    observer.onNext(GrpcMapper.toProto(measurement));
                }
            }
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            } else if (!observer.isCancelled()) {
                observer.onError(GrpcErrorMapper.toStatus(e));
            }
        } finally {
            subscriptionManager.unsubscribe(subscription);
            System.out.println("Abo fuer " + subscription.getStationId() + " beendet (aktive Abos: "
                    + subscriptionManager.getSubscriptionCount() + ")");
        }
    }

    // ---------- Hilfsmethoden ----------

    private String requireStationId(String stationId) {
        if (stationId == null || stationId.isBlank()) {
            throw new IllegalArgumentException("station_id fehlt");
        }
        return stationId;
    }

    // Station inkl. aktueller Warnstufe (neues Feld current_warning_level)
    private Station toProtoWithWarningLevel(com.example.floodmonitor.model.Station station) {
        return GrpcMapper.toProto(station).toBuilder()
                .setCurrentWarningLevel(GrpcMapper.toProto(stationService.getCurrentWarningLevel(station)))
                .build();
    }
}