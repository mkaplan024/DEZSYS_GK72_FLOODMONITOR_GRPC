package com.example.floodmonitor;

import com.example.floodmonitor.grpc.FloodMonitorServiceGrpc;
import com.example.floodmonitor.grpc.GetLatestMeasurementRequest;
import com.example.floodmonitor.grpc.GetStationRequest;
import com.example.floodmonitor.grpc.ListAlertsRequest;
import com.example.floodmonitor.grpc.ListAlertsResponse;
import com.example.floodmonitor.grpc.ListMeasurementsRequest;
import com.example.floodmonitor.grpc.ListMeasurementsResponse;
import com.example.floodmonitor.grpc.ListStationsRequest;
import com.example.floodmonitor.grpc.ListStationsResponse;
import com.example.floodmonitor.grpc.StationStatus;
import com.example.floodmonitor.grpc.SubscribeMeasurementsRequest;
import com.example.floodmonitor.grpc.WarningLevel;
import com.example.floodmonitor.grpcserver.FloodMonitorGrpcService;
import com.example.floodmonitor.grpcserver.GrpcMapper;
import com.example.floodmonitor.model.Measurement;
import com.example.floodmonitor.repository.MeasurementRepository;
import com.example.floodmonitor.service.StationService;
import com.example.floodmonitor.service.SubscriptionManager;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.ClientCallStreamObserver;
import io.grpc.stub.ClientResponseObserver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.Instant;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

// testet die gRPC-Schnittstelle über die generierten Stubs mit einem In-Process-Server
// Simulation ist aus, die Testdaten werden selbst gespeichert bzw. veröffentlicht
@SpringBootTest(properties = {"simulation.enabled=false", "grpc.port=0"})
class FloodMonitorGrpcTest {

    @Autowired
    private FloodMonitorGrpcService grpcService;
    @Autowired
    private StationService stationService;
    @Autowired
    private MeasurementRepository measurementRepository;
    @Autowired
    private SubscriptionManager subscriptionManager;

    private Server server;
    private ManagedChannel channel;
    private FloodMonitorServiceGrpc.FloodMonitorServiceBlockingStub blockingStub;
    private FloodMonitorServiceGrpc.FloodMonitorServiceStub asyncStub;

    @BeforeEach
    void setUp() throws Exception {
        measurementRepository.deleteAll();
        waitFor(() -> subscriptionManager.getSubscriptionCount() == 0);

        // In-Process-Server: läuft im selben Prozess, ohne echten Netzwerk-Port
        String name = InProcessServerBuilder.generateName();
        server = InProcessServerBuilder.forName(name).addService(grpcService).build().start();
        channel = InProcessChannelBuilder.forName(name).build();

        blockingStub = FloodMonitorServiceGrpc.newBlockingStub(channel).withDeadlineAfter(10, TimeUnit.SECONDS);
        asyncStub = FloodMonitorServiceGrpc.newStub(channel);
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        channel.shutdownNow();
        server.shutdownNow();
        server.awaitTermination(2, TimeUnit.SECONDS);
    }

    // ---------- Stationen ----------

    @Test
    void listStations_liefertAlleStationen() {
        ListStationsResponse response = blockingStub.listStations(ListStationsRequest.newBuilder().build());
        assertEquals(4, response.getStationsCount());
    }

    @Test
    void listStations_isActiveWeggelassenIstNichtFalse() {
        // nicht gesetzt = kein Filter
        assertEquals(4, blockingStub.listStations(ListStationsRequest.newBuilder().build()).getStationsCount());

        // false = nur inaktive
        ListStationsResponse inactive = blockingStub.listStations(
                ListStationsRequest.newBuilder().setIsActive(false).build());
        assertEquals(1, inactive.getStationsCount());
        assertEquals("ST-004", inactive.getStations(0).getId());

        // true = nur aktive
        assertEquals(3, blockingStub.listStations(
                ListStationsRequest.newBuilder().setIsActive(true).build()).getStationsCount());
    }

    @Test
    void getStation_vorhandeneStation() {
        var station = blockingStub.getStation(GetStationRequest.newBuilder().setStationId("ST-001").build());
        assertEquals("ST-001", station.getId());
        assertEquals("Donau", station.getRiver());
        assertEquals(450.0, station.getWarningWaterLevel());
        assertTrue(station.getIsActive());
        assertEquals(StationStatus.STATION_STATUS_ONLINE, station.getStatus());
    }

    @Test
    void getStation_unbekannteStationGibtNotFound() {
        assertEquals(Status.Code.NOT_FOUND, codeOf(() ->
                blockingStub.getStation(GetStationRequest.newBuilder().setStationId("ST-999").build())));
    }

    // ---------- Messungen ----------

    @Test
    void getLatestMeasurement_liefertNeuesteMessung() {
        Instant now = Instant.now();
        measurementRepository.save(measurement("ST-001", now.minusSeconds(20), 300));
        measurementRepository.save(measurement("ST-001", now.minusSeconds(10), 310));

        var latest = blockingStub.getLatestMeasurement(
                GetLatestMeasurementRequest.newBuilder().setStationId("ST-001").build());
        assertEquals(310, latest.getWaterLevel());
    }

    @Test
    void getLatestMeasurement_ohneMessungGibtNotFound() {
        assertEquals(Status.Code.NOT_FOUND, codeOf(() -> blockingStub.getLatestMeasurement(
                GetLatestMeasurementRequest.newBuilder().setStationId("ST-002").build())));
    }

    @Test
    void listMeasurements_filtertNachZeitraum() {
        Instant base = Instant.parse("2026-12-15T12:00:00Z");
        measurementRepository.save(measurement("ST-001", base.minusSeconds(300), 301));
        measurementRepository.save(measurement("ST-001", base.minusSeconds(200), 302));
        measurementRepository.save(measurement("ST-001", base.minusSeconds(100), 303));

        ListMeasurementsResponse response = blockingStub.listMeasurements(ListMeasurementsRequest.newBuilder()
                .setStationId("ST-001")
                .setFromTime(GrpcMapper.toTimestamp(base.minusSeconds(250)))
                .setToTime(GrpcMapper.toTimestamp(base.minusSeconds(150)))
                .build());

        assertEquals(1, response.getMeasurementsCount());
        assertEquals(302, response.getMeasurements(0).getWaterLevel());
    }

    @Test
    void listMeasurements_fromNachToGibtInvalidArgument() {
        Instant base = Instant.parse("2026-12-15T12:00:00Z");
        assertEquals(Status.Code.INVALID_ARGUMENT, codeOf(() -> blockingStub.listMeasurements(
                ListMeasurementsRequest.newBuilder()
                        .setStationId("ST-001")
                        .setFromTime(GrpcMapper.toTimestamp(base))
                        .setToTime(GrpcMapper.toTimestamp(base.minusSeconds(60)))
                        .build())));
    }

    @Test
    void listMeasurements_defaultLimitUndGrenzen() {
        Instant base = Instant.parse("2026-12-15T12:00:00Z");
        for (int i = 0; i < 150; i++) {
            measurementRepository.save(measurement("ST-001", base.plusSeconds(i), 300));
        }

        // nicht gesetzt = 100
        assertEquals(100, blockingStub.listMeasurements(
                ListMeasurementsRequest.newBuilder().setStationId("ST-001").build()).getMeasurementsCount());

        // 1000 ist erlaubt
        assertEquals(150, blockingStub.listMeasurements(
                        ListMeasurementsRequest.newBuilder().setStationId("ST-001").setLimit(1000).build())
                .getMeasurementsCount());

        // 0 und 1001 sind nicht erlaubt
        assertEquals(Status.Code.INVALID_ARGUMENT, codeOf(() -> blockingStub.listMeasurements(
                ListMeasurementsRequest.newBuilder().setStationId("ST-001").setLimit(0).build())));
        assertEquals(Status.Code.INVALID_ARGUMENT, codeOf(() -> blockingStub.listMeasurements(
                ListMeasurementsRequest.newBuilder().setStationId("ST-001").setLimit(1001).build())));
    }

    @Test
    void listMeasurements_leereListe() {
        ListMeasurementsResponse response = blockingStub.listMeasurements(
                ListMeasurementsRequest.newBuilder().setStationId("ST-002").build());
        assertEquals(0, response.getMeasurementsCount());
    }

    // ---------- Warnstufen und Alarme ----------

    @Test
    void warnstufen_mitGrenzwerten() {
        // ST-001: Warnung ab 450, kritisch ab 600
        double[] waterLevels = {449.9, 450.0, 599.9, 600.0};
        WarningLevel[] expected = {
                WarningLevel.WARNING_LEVEL_NORMAL,
                WarningLevel.WARNING_LEVEL_WARNING,
                WarningLevel.WARNING_LEVEL_WARNING,
                WarningLevel.WARNING_LEVEL_CRITICAL
        };

        for (int i = 0; i < waterLevels.length; i++) {
            measurementRepository.deleteAll();
            measurementRepository.save(measurement("ST-001", Instant.now(), waterLevels[i]));

            var latest = blockingStub.getLatestMeasurement(
                    GetLatestMeasurementRequest.newBuilder().setStationId("ST-001").build());
            assertEquals(expected[i], latest.getWarningLevel(), "Wasserstand " + waterLevels[i]);
        }
    }

    @Test
    void listAlerts_nurWarningUndCritical() {
        Instant now = Instant.now();
        measurementRepository.save(measurement("ST-001", now, 500)); // WARNING
        measurementRepository.save(measurement("ST-002", now, 300)); // NORMAL
        measurementRepository.save(measurement("ST-003", now, 650)); // CRITICAL

        ListAlertsResponse all = blockingStub.listAlerts(ListAlertsRequest.newBuilder().build());
        assertEquals(2, all.getAlertsCount());

        ListAlertsResponse critical = blockingStub.listAlerts(ListAlertsRequest.newBuilder()
                .setWarningLevel(WarningLevel.WARNING_LEVEL_CRITICAL).build());
        assertEquals(1, critical.getAlertsCount());
        assertEquals("ST-003", critical.getAlerts(0).getStationId());
    }

    @Test
    void listAlerts_veralteteMessungIstKeinAlarm() {
        // Messung vor einer Stunde -> älter als 3 Intervalle -> UNKNOWN -> kein Alarm
        measurementRepository.save(measurement("ST-001", Instant.now().minusSeconds(3600), 500));

        assertEquals(0, blockingStub.listAlerts(ListAlertsRequest.newBuilder().build()).getAlertsCount());
    }

    // ---------- Streaming ----------

    @Test
    void subscribe_liefertMehrereNeueMessungen() throws Exception {
        Collector collector = subscribe("ST-001", WarningLevel.WARNING_LEVEL_UNSPECIFIED);
        waitFor(() -> subscriptionManager.getSubscriptionCount() == 1);

        // steuerbarer "Simulator": Messungen direkt veröffentlichen
        subscriptionManager.publish(measurement("ST-001", Instant.now(), 300));
        subscriptionManager.publish(measurement("ST-001", Instant.now(), 310));
        subscriptionManager.publish(measurement("ST-001", Instant.now(), 320));

        assertEquals(300, next(collector).getWaterLevel());
        assertEquals(310, next(collector).getWaterLevel());
        assertEquals(320, next(collector).getWaterLevel());
    }

    @Test
    void subscribe_keineAltenMessungen() throws Exception {
        // diese Messung gibt es schon vor dem Abo -> darf nicht kommen (kein Replay)
        measurementRepository.save(measurement("ST-001", Instant.now(), 300));

        Collector collector = subscribe("ST-001", WarningLevel.WARNING_LEVEL_UNSPECIFIED);
        waitFor(() -> subscriptionManager.getSubscriptionCount() == 1);

        assertNull(collector.received.poll(700, TimeUnit.MILLISECONDS));
    }

    @Test
    void subscribe_andereStationenUndWarnstufenWerdenAusgeschlossen() throws Exception {
        Collector collector = subscribe("ST-001", WarningLevel.WARNING_LEVEL_WARNING);
        waitFor(() -> subscriptionManager.getSubscriptionCount() == 1);

        subscriptionManager.publish(measurement("ST-002", Instant.now(), 600)); // andere Station
        subscriptionManager.publish(measurement("ST-001", Instant.now(), 300)); // NORMAL
        subscriptionManager.publish(measurement("ST-001", Instant.now(), 500)); // WARNING -> passt

        var received = next(collector);
        assertEquals("ST-001", received.getStationId());
        assertEquals(500, received.getWaterLevel());
        assertNull(collector.received.poll(700, TimeUnit.MILLISECONDS));
    }

    @Test
    void subscribe_aboWirdNachCancelEntfernt() throws Exception {
        Collector collector = subscribe("ST-001", WarningLevel.WARNING_LEVEL_UNSPECIFIED);
        waitFor(() -> subscriptionManager.getSubscriptionCount() == 1);

        collector.call.cancel("Test bricht ab", null);

        assertTrue(collector.done.await(3, TimeUnit.SECONDS));
        assertEquals(Status.Code.CANCELLED, Status.fromThrowable(collector.error).getCode());
        waitFor(() -> subscriptionManager.getSubscriptionCount() == 0);
    }

    @Test
    void subscribe_deadlineExceeded() throws Exception {
        Collector collector = new Collector();
        asyncStub.withDeadlineAfter(300, TimeUnit.MILLISECONDS).subscribeMeasurements(
                SubscribeMeasurementsRequest.newBuilder().setStationId("ST-001").build(), collector);

        assertTrue(collector.done.await(3, TimeUnit.SECONDS));
        assertEquals(Status.Code.DEADLINE_EXCEEDED, Status.fromThrowable(collector.error).getCode());
        waitFor(() -> subscriptionManager.getSubscriptionCount() == 0);
    }

    @Test
    void subscribe_unbekannteStationGibtNotFound() throws Exception {
        Collector collector = subscribe("ST-999", WarningLevel.WARNING_LEVEL_UNSPECIFIED);

        assertTrue(collector.done.await(3, TimeUnit.SECONDS));
        assertEquals(Status.Code.NOT_FOUND, Status.fromThrowable(collector.error).getCode());
        assertEquals(0, subscriptionManager.getSubscriptionCount());
    }

    // ---------- Mapping ----------

    @Test
    void mapper_behaeltZeitstempelUndEnums() {
        Instant time = Instant.parse("2026-12-15T12:00:00.123456789Z");

        assertEquals(time, GrpcMapper.toInstant(GrpcMapper.toTimestamp(time)));
        assertEquals(WarningLevel.WARNING_LEVEL_CRITICAL,
                GrpcMapper.toProto(com.example.floodmonitor.model.WarningLevel.CRITICAL));
        assertEquals(StationStatus.STATION_STATUS_OFFLINE,
                GrpcMapper.toProto(com.example.floodmonitor.model.StationStatus.OFFLINE));
        assertNull(GrpcMapper.toDomain(WarningLevel.WARNING_LEVEL_UNSPECIFIED));
        assertEquals(com.example.floodmonitor.model.WarningLevel.WARNING,
                GrpcMapper.toDomain(WarningLevel.WARNING_LEVEL_WARNING));

        // auch über gRPC bleibt der Zeitstempel bis auf die Nanosekunde gleich
        measurementRepository.save(measurement("ST-001", time, 300));
        var latest = blockingStub.getLatestMeasurement(
                GetLatestMeasurementRequest.newBuilder().setStationId("ST-001").build());
        assertEquals(time, GrpcMapper.toInstant(latest.getTimestamp()));
        assertEquals(WarningLevel.WARNING_LEVEL_NORMAL, latest.getWarningLevel());
    }

    // ---------- Hilfsmethoden ----------

    // feste Testmessung, Warnstufe wird wie in der Simulation berechnet
    private Measurement measurement(String stationId, Instant time, double waterLevel) {
        Measurement m = new Measurement(stationId, time, waterLevel, waterLevel * 2.5, 0.0, 10.0, 80,
                com.example.floodmonitor.model.StationStatus.ONLINE, null);
        m.setWarningLevel(stationService.calculateWarningLevel(stationService.getStation(stationId), m));
        return m;
    }

    private Status.Code codeOf(Executable call) {
        StatusRuntimeException e = assertThrows(StatusRuntimeException.class, call);
        return e.getStatus().getCode();
    }

    private Collector subscribe(String stationId, WarningLevel level) {
        Collector collector = new Collector();
        asyncStub.subscribeMeasurements(SubscribeMeasurementsRequest.newBuilder()
                .setStationId(stationId)
                .setWarningLevel(level)
                .build(), collector);
        return collector;
    }

    private com.example.floodmonitor.grpc.Measurement next(Collector collector) throws InterruptedException {
        com.example.floodmonitor.grpc.Measurement m = collector.received.poll(3, TimeUnit.SECONDS);
        assertNotNull(m, "keine Messung empfangen");
        return m;
    }

    // wartet maximal 3 Sekunden, bis die Bedingung erfüllt ist
    private void waitFor(BooleanSupplier condition) throws InterruptedException {
        long end = System.currentTimeMillis() + 3000;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > end) {
                fail("Bedingung wurde nicht rechtzeitig erfuellt");
            }
            Thread.sleep(20);
        }
    }

    // sammelt alles, was der Server beim Abo schickt
    private static class Collector
            implements ClientResponseObserver<SubscribeMeasurementsRequest, com.example.floodmonitor.grpc.Measurement> {

        final BlockingQueue<com.example.floodmonitor.grpc.Measurement> received = new LinkedBlockingQueue<>();
        final CountDownLatch done = new CountDownLatch(1);
        volatile ClientCallStreamObserver<SubscribeMeasurementsRequest> call;
        volatile Throwable error;

        @Override
        public void beforeStart(ClientCallStreamObserver<SubscribeMeasurementsRequest> requestStream) {
            call = requestStream; // damit der Test das Abo abbrechen kann
        }

        @Override
        public void onNext(com.example.floodmonitor.grpc.Measurement value) {
            received.add(value);
        }

        @Override
        public void onError(Throwable t) {
            error = t;
            done.countDown();
        }

        @Override
        public void onCompleted() {
            done.countDown();
        }
    }
}