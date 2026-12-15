package com.example.floodmonitor.grpcserver;

import com.example.floodmonitor.exception.StationNotFoundException;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;

// zentrale Stelle: Java-Exception -> gRPC-Statuscode
// so wird nie ein Stacktrace an den Client geschickt
public class GrpcErrorMapper {

    private GrpcErrorMapper() {
    }

    public static StatusRuntimeException toStatus(Exception e) {
        // ist schon ein gRPC-Fehler, z.B. RESOURCE_EXHAUSTED beim Streaming
        if (e instanceof StatusRuntimeException statusException) {
            return statusException;
        }
        // Station gibt es nicht
        if (e instanceof StationNotFoundException) {
            return Status.NOT_FOUND
                    .withDescription(e.getMessage())
                    .asRuntimeException();
        }
        // ungültige Eingabe, z.B. from nach to oder limit außerhalb 1-1000
        if (e instanceof IllegalArgumentException) {
            return Status.INVALID_ARGUMENT
                    .withDescription(e.getMessage())
                    .asRuntimeException();
        }
        // alles andere ist ein unerwarteter Fehler: nur am Server ausgeben, Client bekommt kurze Meldung
        System.out.println("Interner Fehler: " + e);
        return Status.INTERNAL
                .withDescription("Interner Serverfehler")
                .asRuntimeException();
    }
}