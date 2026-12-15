package com.example.floodmonitor.grpcserver;

import io.grpc.Server;
import io.grpc.ServerBuilder;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;

// startet den gRPC-Server zusammen mit Spring Boot
@Component
public class GrpcServer {

    @Value("${grpc.port:9090}")
    private int port;

    private Server server;

    @PostConstruct
    public void start() throws IOException {
        server = ServerBuilder.forPort(port)
                .build()
                .start();
        System.out.println("gRPC-Server laeuft auf Port " + server.getPort());
    }

    @PreDestroy
    public void stop() {
        if (server != null) {
            server.shutdown();
            System.out.println("gRPC-Server wurde gestoppt");
        }
    }
}