package com.example.floodmonitor.grpcserver;

import io.grpc.Server;
import io.grpc.ServerBuilder;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

// startet den gRPC-Server zusammen mit Spring Boot
@Component
public class GrpcServer {

    @Value("${grpc.port:9090}")
    private int port;

    private final FloodMonitorGrpcService floodMonitorGrpcService;
    private Server server;

    public GrpcServer(FloodMonitorGrpcService floodMonitorGrpcService) {
        this.floodMonitorGrpcService = floodMonitorGrpcService;
    }

    @PostConstruct
    public void start() throws IOException {
        server = ServerBuilder.forPort(port)
                .addService(floodMonitorGrpcService)
                .build()
                .start();
        System.out.println("gRPC-Server laeuft auf Port " + server.getPort());
    }

    @PreDestroy
    public void stop() throws InterruptedException {
        if (server != null) {
            server.shutdown();
            // laufende Streams enden nie von selbst, deshalb nach 3 Sekunden hart beenden
            if (!server.awaitTermination(3, TimeUnit.SECONDS)) {
                server.shutdownNow();
            }
            System.out.println("gRPC-Server wurde gestoppt");
        }
    }
}