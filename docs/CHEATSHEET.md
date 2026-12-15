# Cheatsheet GK7.2 – gRPC

## 1. Was ist gRPC und wie unterscheidet es sich von REST?
gRPC ist ein Framework für Remote Procedure Calls. Der Client ruft eine Methode am Server auf, fast so als wäre sie lokal (über einen Stub). Die Schnittstelle steht in einer `.proto`-Datei, die Daten werden binär mit Protobuf über HTTP/2 geschickt.
Bei REST in GK7.1 hatte ich Ressourcen mit URLs (`/api/v1/stations/ST-001`) und HTTP-Methoden (GET), die Daten waren JSON oder XML. Bei gRPC rufe ich stattdessen Methoden auf (`GetStation`), und es gibt Streaming, zum Beispiel bei `SubscribeMeasurements`.
Quelle: https://grpc.io/docs/what-is-grpc/introduction/

## 2. Welche Rolle spielt HTTP/2?
HTTP/2 ist das Transportprotokoll von gRPC. Damit können mehrere Aufrufe gleichzeitig über eine einzige Verbindung laufen (Multiplexing). Die Daten werden binär in Frames geschickt und die Header werden komprimiert. Jeder gRPC-Aufruf ist ein HTTP/2-Stream, deshalb ist Streaming überhaupt möglich. Den Status schickt der Server am Ende im Trailer.
Quelle: https://grpc.io/docs/guides/concepts/

## 3. Was sind Protocol Buffers und wofür ist die .proto-Datei?
Protocol Buffers (Protobuf) sind ein sprachunabhängiges Format, um Daten binär und klein zu speichern bzw. zu verschicken. In der `.proto`-Datei stehen die Messages (z.B. `Station`, `Measurement`), Enums und der Service mit seinen Methoden. Aus dieser Datei wird der Code erzeugt, bei mir Java mit Gradle und Python mit `grpc_tools`. Die Datei ist also der Vertrag zwischen Client und Server.
Quelle: https://protobuf.dev/overview/

## 4. Was wird in Java generiert und was muss man selbst schreiben?
Generiert werden die Klassen für alle Messages mit Buildern und Gettern (`Station`, `ListStationsRequest` ...), die Enums und die Klasse `FloodMonitorServiceGrpc`. Diese enthält die Stubs (blocking und async) und die Basisklasse `FloodMonitorServiceImplBase`.
Selbst schreiben musste ich: die Service-Implementierung (`FloodMonitorGrpcService`), das Starten des Servers (`GrpcServer`), den Mapper, das Fehler-Mapping und die eigentliche Logik (`StationService` war schon da).
Quelle: https://grpc.io/docs/languages/java/basics/

## 5. Unterschied unary, server-streaming, client-streaming, bidirektional
- Unary: 1 Request, 1 Response, z.B. `GetStation`
- Server-Streaming: 1 Request, der Server schickt viele Responses, z.B. `SubscribeMeasurements`
- Client-Streaming: der Client schickt viele Requests, der Server antwortet einmal (z.B. viele Messungen hochladen)
- Bidirektional: beide schicken unabhängig voneinander Streams (z.B. ein Chat)

Quelle: https://grpc.io/docs/guides/concepts/

## 6. Warum müssen die Feldnummern gleich bleiben?
Im Binärformat wird nicht der Feldname geschickt, sondern nur die Nummer. Wenn man eine Nummer ändert, liest ein alter Client die Daten in das falsche Feld oder gar nicht. Gelöschte Nummern sollte man mit `reserved` sperren, damit sie nicht wiederverwendet werden. Neue Felder bekommen einfach eine neue Nummer. So habe ich es bei `current_warning_level = 10` gemacht, und der alte Client hat weiter funktioniert.
Quelle: https://protobuf.dev/programming-guides/proto3/

## 7. Weggelassenes Feld vs. Feld mit Standardwert, wie zeigt man Presence?
Bei einem normalen Feld in proto3 (z.B. `bool`) ist „nicht gesetzt“ und „false“ dasselbe, beides wird nicht übertragen. Der Server kann es nicht unterscheiden.
Lösung: `optional` verwenden, dann gibt es eine has-Methode (`hasIsActive()` in Java, `HasField('is_active')` in Python). Andere Möglichkeiten sind Wrapper-Typen (`google.protobuf.BoolValue`) oder `oneof`. Felder, die selbst Messages sind (z.B. `Timestamp`), haben automatisch Presence.
Bei mir: `optional bool is_active` (weggelassen = alle Stationen, false = nur inaktive) und `optional int32 limit`.
Quelle: https://protobuf.dev/programming-guides/field_presence/

## 8. gRPC-Statuscodes vs. HTTP-Statuscodes
HTTP-Statuscodes (200, 400, 404 ...) gehören zum HTTP-Protokoll. gRPC hat eigene Codes (0 OK bis 16 UNAUTHENTICATED), die im Trailer `grpc-status` mitgeschickt werden. Der HTTP-Status ist bei gRPC fast immer 200, auch wenn ein Fehler passiert.
Ungefähre Entsprechungen: NOT_FOUND ≈ 404, INVALID_ARGUMENT ≈ 400, UNAVAILABLE ≈ 503, DEADLINE_EXCEEDED ≈ 504. Für 204 gibt es nichts, deshalb gebe ich bei „keine Messung“ NOT_FOUND zurück.
Quelle: https://grpc.io/docs/guides/status-codes/

## 9. Was sind Deadlines und Cancellation und warum sind sie bei Streams wichtig?
Eine Deadline sagt, wie lange der Client höchstens wartet. Danach endet der Aufruf mit DEADLINE_EXCEEDED. Ohne Deadline wartet ein Client im schlimmsten Fall für immer.
Cancellation heißt, dass der Client (oder Server) einen Aufruf abbricht und die andere Seite das mitbekommt.
Bei langen Streams ist das wichtig, weil sonst Abos ewig weiterlaufen, auch wenn der Client weg ist. Dann bleiben Threads und Warteschlangen im Speicher. Bei mir meldet der Cancel-Handler das Abo sofort ab, und im `finally` wird es auf jeden Fall entfernt.
Quellen: https://grpc.io/docs/guides/deadlines/ , https://grpc.io/docs/guides/cancellation/

## 10. Aufgaben von Channel, Stub und Server-Interceptor
- Channel: die Verbindung zum Server (host:port). Man soll ihn wiederverwenden und am Ende schließen.
- Stub: das generierte Objekt, mit dem der Client die Methoden aufruft. Er macht aus dem Methodenaufruf eine Nachricht.
- Server-Interceptor: Code, der am Server vor jedem Aufruf läuft, z.B. für Logging, Authentifizierung (API-Key prüfen) oder Fehlerbehandlung.
  Ich habe statt eines Interceptors eine Utility-Klasse (`GrpcErrorMapper`) für das Fehler-Mapping verwendet, das war laut Aufgabe auch erlaubt.

Quellen: https://grpc.io/docs/guides/concepts/ , https://grpc.io/docs/guides/interceptors/

## 11. Warum kann man gRPC im Browser nicht wie REST aufrufen?
Die Browser-APIs (fetch, XHR) geben nicht genug Kontrolle über HTTP/2. Zum Beispiel kann man die Trailer nicht lesen, in denen der gRPC-Status steht. Deshalb gibt es gRPC-Web mit einem eigenen Protokoll und einem Proxy (z.B. Envoy), der zwischen Browser und gRPC-Server übersetzt. Außerdem braucht man einen generierten Client, weil die Daten binär sind. Einen REST-Endpunkt kann man dagegen direkt mit einer URL oder mit fetch aufrufen.
Quelle: https://grpc.io/blog/state-of-grpc-web/

## 12. Was muss man ändern, wenn eine neue RPC dazukommt?
1. In `flood_monitor.proto` die neue `rpc` und neue Request/Response-Messages hinzufügen (bestehende Nummern nicht ändern)
2. `.\gradlew.bat clean build`, damit der Java-Code neu erzeugt wird
3. In `FloodMonitorGrpcService` die neue Methode überschreiben, sonst kommt UNIMPLEMENTED
4. Falls nötig Logik im `StationService` und Mapping im `GrpcMapper` ergänzen
5. Im Client `generate.bat` ausführen und einen neuen Befehl in `flood_client.py` einbauen
6. Tests und Dokumentation ergänzen

Neu registrieren muss man nichts, weil der ganze Service schon in `GrpcServer` angemeldet ist.
Quelle: https://grpc.io/docs/languages/java/basics/

## 13. Ist gRPC immer schneller oder besser als REST?
Nein. gRPC ist oft schneller bei vielen kleinen Nachrichten zwischen Services, bei hoher Last und bei Streaming, weil die Daten binär sind und HTTP/2 Verbindungen wiederverwendet. REST ist besser für Browser, öffentliche APIs, einfaches Testen (lesbares JSON) und HTTP-Caching.
Wenn man es messen will, muss man darauf achten: gleiche Hardware und gleiches Netzwerk, gleiche Nachrichtengröße, gleich viele parallele Aufrufe, Verbindungen wiederverwenden, Aufwärmphase (Java JIT), mehrere Durchläufe, und ob man Latenz oder Durchsatz misst.
Bei meinem Projekt kommt nur alle 10 Sekunden eine Messung, da ist die Geschwindigkeit egal. Der echte Vorteil ist hier das Streaming.
Quelle: https://grpc.io/docs/guides/benchmarking/