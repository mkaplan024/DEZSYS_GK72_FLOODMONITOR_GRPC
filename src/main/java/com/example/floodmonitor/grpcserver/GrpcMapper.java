package com.example.floodmonitor.grpcserver;

import com.example.floodmonitor.grpc.Location;
import com.example.floodmonitor.grpc.Measurement;
import com.example.floodmonitor.grpc.Station;
import com.example.floodmonitor.grpc.StationStatus;
import com.example.floodmonitor.grpc.WarningLevel;
import com.google.protobuf.Timestamp;

import java.time.Instant;

// wandelt Domain-Objekte (Paket model) in Protobuf-Objekte (Paket grpc) um und zurück.
// Station, Measurement usw. gibt es in beiden Paketen, deshalb steht bei model der ganze Paketname.
public class GrpcMapper {

    private GrpcMapper() {
    }

    // ---------- Station ----------

    public static Station toProto(com.example.floodmonitor.model.Station station) {
        Station.Builder builder = Station.newBuilder()
                .setId(station.getId())
                .setName(station.getName())
                .setRiver(station.getRiver())
                .setNormalWaterLevel(station.getNormalWaterLevel())
                .setWarningWaterLevel(station.getWarningWaterLevel())
                .setCriticalWaterLevel(station.getCriticalWaterLevel())
                .setIsActive(station.isActive())
                .setStatus(toProto(station.getStatus()));

        if (station.getLocation() != null) {
            builder.setLocation(Location.newBuilder()
                    .setLatitude(station.getLocation().getLatitude())
                    .setLongitude(station.getLocation().getLongitude()));
        }

        return builder.build();
    }

    // ---------- Measurement ----------

    public static Measurement toProto(com.example.floodmonitor.model.Measurement measurement) {
        Measurement.Builder builder = Measurement.newBuilder()
                .setStationId(measurement.getStationId())
                .setWaterLevel(measurement.getWaterLevel())
                .setFlowRate(measurement.getFlowRate())
                .setRainfall(measurement.getRainfall())
                .setTemperature(measurement.getTemperature())
                .setBatteryLevel(measurement.getBatteryLevel())
                .setStatus(toProto(measurement.getStatus()))
                .setWarningLevel(toProto(measurement.getWarningLevel()));

        if (measurement.getTimestamp() != null) {
            builder.setTimestamp(toTimestamp(measurement.getTimestamp()));
        }

        return builder.build();
    }

    // ---------- Enums ----------

    public static WarningLevel toProto(com.example.floodmonitor.model.WarningLevel level) {
        if (level == null) {
            return WarningLevel.WARNING_LEVEL_UNSPECIFIED;
        }
        return switch (level) {
            case NORMAL -> WarningLevel.WARNING_LEVEL_NORMAL;
            case WARNING -> WarningLevel.WARNING_LEVEL_WARNING;
            case CRITICAL -> WarningLevel.WARNING_LEVEL_CRITICAL;
            default -> WarningLevel.WARNING_LEVEL_UNKNOWN;
        };
    }

    public static StationStatus toProto(com.example.floodmonitor.model.StationStatus status) {
        if (status == null) {
            return StationStatus.STATION_STATUS_UNSPECIFIED;
        }
        return switch (status) {
            case ONLINE -> StationStatus.STATION_STATUS_ONLINE;
            case MAINTENANCE -> StationStatus.STATION_STATUS_MAINTENANCE;
            case OFFLINE -> StationStatus.STATION_STATUS_OFFLINE;
            default -> StationStatus.STATION_STATUS_UNSPECIFIED;
        };
    }

    // Filter vom Client: UNSPECIFIED = kein Filter (null)
    public static com.example.floodmonitor.model.WarningLevel toDomain(WarningLevel level) {
        return switch (level) {
            case WARNING_LEVEL_UNSPECIFIED -> null;
            case WARNING_LEVEL_NORMAL -> com.example.floodmonitor.model.WarningLevel.NORMAL;
            case WARNING_LEVEL_WARNING -> com.example.floodmonitor.model.WarningLevel.WARNING;
            case WARNING_LEVEL_CRITICAL -> com.example.floodmonitor.model.WarningLevel.CRITICAL;
            case WARNING_LEVEL_UNKNOWN -> com.example.floodmonitor.model.WarningLevel.UNKNOWN;
            // UNRECOGNIZED = Zahl, die es im Vertrag nicht gibt
            default -> throw new IllegalArgumentException("Unbekannte Warnstufe: " + level);
        };
    }

    // ---------- Zeit ----------

    public static Timestamp toTimestamp(Instant instant) {
        return Timestamp.newBuilder()
                .setSeconds(instant.getEpochSecond())
                .setNanos(instant.getNano())
                .build();
    }

    public static Instant toInstant(Timestamp timestamp) {
        return Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos());
    }
}