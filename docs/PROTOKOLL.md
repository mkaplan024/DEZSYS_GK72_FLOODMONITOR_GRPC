# Protokoll DEZSYS GK7.2 - Flood Monitor gRPC

## 1. Projekt einrichten

### 1.1 Neues Repository

Als Ausgangspunkt habe ich mein Projekt aus GK7.1 (Flood Monitor REST) verwendet. Damit das alte Repository unverändert bleibt, habe ich es in einen neuen Ordner geklont und das Remote auf das neue Repository umgestellt:

```
git clone https://github.com/mkaplan024/DEZSYS_GK71_FLOODMONITOR_REST.git DEZSYS_GK72_FLOODMONITOR_GRPC
cd DEZSYS_GK72_FLOODMONITOR_GRPC
git remote set-url origin https://github.com/mkaplan024/DEZSYS_GK72_FLOODMONITOR_GRPC.git
git push -u origin main
```

Dadurch sind auch die Commits aus GK7.1 im neuen Repository sichtbar.

Verwendet werden Java 17 (IntelliJ: Projekt-SDK und Gradle JVM) und Python 3.14.

**Problem:** Beim ersten Versuch habe ich beim `git clone` den neuen Ordnernamen vergessen. Git wollte deshalb in den schon vorhandenen Ordner des alten Projekts klonen und hat abgebrochen.

### 1.2 gRPC und Protobuf einbinden

In `build.gradle` habe ich das Plugin `com.google.protobuf` (Version 0.9.4) und die gRPC-Abhängigkeiten eingebunden (gRPC 1.68.1, Protobuf 3.25.5):

| Abhängigkeit | Wofür |
|---|---|
| grpc-protobuf, grpc-stub | gRPC-Bibliotheken für Java |
| grpc-netty-shaded | HTTP/2-Transport |
| annotations-api | wird vom erzeugten Code gebraucht |
| grpc-inprocess, grpc-testing | für die Tests |

Das Protobuf-Plugin lädt beim Bauen den Protobuf-Compiler `protoc` und das gRPC-Plugin automatisch herunter und erzeugt aus allen Dateien in `src/main/proto` Java-Code. Man muss also nie selbst `protoc` ausführen:

```
.\gradlew.bat clean build
```

Als erste Datei habe ich `src/main/proto/flood_monitor.proto` mit den beiden Enums `WarningLevel` und `StationStatus` angelegt. Die Enum-Werte haben ein Präfix (z. B. `WARNING_LEVEL_NORMAL`) und einen Wert `UNSPECIFIED = 0`, wie es in Protobuf üblich ist. Der erzeugte Code landet in `build/generated/source/proto/main/java` und wird nicht committet, weil er bei jedem Build neu erzeugt wird.

![Automatisch erzeugte Klassen](screenshots/generierter-code.png)

### 1.3 gRPC-Server starten

Spring Boot verwaltet weiterhin die Anwendung. Die Klasse `GrpcServer` startet beim Hochfahren (`@PostConstruct`) zusätzlich einen gRPC-Server und stoppt ihn beim Beenden (`@PreDestroy`). Der Port ist in `application.properties` einstellbar:

```
grpc.port=9090
```

Die REST-Schnittstelle aus GK7.1 läuft parallel weiter auf Port 8080.

Damit die Tests nicht mit einer laufenden Anwendung um Port 9090 streiten, verwenden sie `grpc.port=0`. Dann sucht sich der Server einen freien Port.

```
gRPC-Server laeuft auf Port 9090
...
Tomcat started on port 8080 (http)
```

**Problem:** Umlaute in `System.out.println` wurden in PowerShell falsch angezeigt („lõuft“). Deshalb schreibe ich in Konsolenausgaben „ae“ statt „ä“.

### 1.4 Python-Client vorbereiten

Der Python-Client liegt im Ordner `client`. Benötigt werden die Pakete `grpcio` und `grpcio-tools` (`client/requirements.txt`):

```
python -m pip install -r client/requirements.txt
```

Das Skript `client/generate.bat` erzeugt aus derselben Datei `flood_monitor.proto` wie bei Java die Python-Dateien `flood_monitor_pb2.py` (Nachrichten und Enums) und `flood_monitor_pb2_grpc.py` (Stubs):

```
.\client\generate.bat
```

Die erzeugten Dateien stehen in der `.gitignore`, weil man sie jederzeit neu erzeugen kann. Test, ob Python die erzeugten Klassen lesen kann:

```
python -c "import flood_monitor_pb2; print(flood_monitor_pb2.WARNING_LEVEL_CRITICAL)"
3
```

**Problem:** Der gRPC-Server ist nach dem Verschieben der Klasse `GrpcServer` nicht mehr gestartet. Die Klasse lag zuerst im falschen Ordner (`src/main/java/grpcserver`). Nach dem Verschieben in `com.example.floodmonitor.grpcserver` musste ich prüfen, dass auch die `package`-Zeile stimmt, sonst findet Spring die Klasse nicht.

## 2. Simulation erweitern

### 2.1 Ziel
Die bestehende Simulation aus GK7.1 soll neue Messungen nicht nur speichern, sondern auch an gRPC-Abonnenten weitergeben. Es wird kein zweiter Simulator gebaut, REST und gRPC verwenden dieselbe Simulation und denselben Speicher.

### 2.2 Umsetzung
Dafür wurden zwei neue Klassen im Paket `service` angelegt:

- `MeasurementSubscription`: ein einzelnes Abo mit `stationId` und optionaler `warningLevel` (null = alle Warnstufen). Jedes Abo hat eine eigene begrenzte Warteschlange (`ArrayBlockingQueue`, maximal 100 Messungen).
- `SubscriptionManager`: verwaltet alle aktiven Abos in einer `CopyOnWriteArrayList`. Die Methode `publish()` gibt eine neue Messung an alle passenden Abos weiter.

Im `SimulationService` wird direkt nach `measurementRepository.save(measurement)` zusätzlich `subscriptionManager.publish(measurement)` aufgerufen.

### 2.3 Designentscheidungen
- **Kein Replay:** Ein Abo bekommt nur Messungen, die nach seiner Registrierung veröffentlicht werden. Alte Messungen werden nicht nachgeschickt.
- **Begrenzter Puffer:** Die Warteschlange hat maximal 100 Einträge. Wenn ein Client zu langsam liest und die Warteschlange voll ist, wird ein Überlauf-Flag gesetzt. Der Stream wird dann später mit `RESOURCE_EXHAUSTED` beendet, damit der Speicher nicht unbegrenzt wächst.
- **Thread-Sicherheit:** Die Simulation läuft in einem eigenen Scheduler-Thread, während sich gRPC-Clients in anderen Threads an- und abmelden. Deshalb wird eine `CopyOnWriteArrayList` für die Abos und eine `ArrayBlockingQueue` pro Abo verwendet.

### 2.4 Test
`.\gradlew.bat test` war erfolgreich, alle bestehenden REST-Tests laufen weiterhin. Beim Start mit `.\gradlew.bat bootRun` laufen gRPC-Server und Simulation wie vorher:

```
gRPC-Server laeuft auf Port 9090
Neue Messung ST-001: Wasserstand=250.0 cm, Regen=0.0 mm/h, Durchfluss=625.0 m3/s, Akku=65 %, Status=ONLINE, Warnstufe=NORMAL
Neue Messung ST-002: Wasserstand=300.0 cm, Regen=0.0 mm/h, Durchfluss=750.0 m3/s, Akku=69 %, Status=ONLINE, Warnstufe=NORMAL
Neue Messung ST-003: Wasserstand=200.0 cm, Regen=0.0 mm/h, Durchfluss=500.0 m3/s, Akku=73 %, Status=ONLINE, Warnstufe=NORMAL
```

Ob die Abos die Messungen wirklich bekommen, kann erst mit dem Streaming in Punkt 5 geprüft werden.

## 3. Warnstufen und Alarme

### 3.1 Wiederverwendung der Logik aus GK7.1
Die Warnstufen-Berechnung war schon im `StationService` aus GK7.1 vorhanden und erfüllt die Anforderungen. Sie wurde nicht verändert. REST und gRPC verwenden dieselben Methoden, dadurch gibt es keine doppelte Logik.

### 3.2 Regeln
Die Warnstufe einer Messung wird in `calculateWarningLevel()` berechnet:

| Bedingung | Warnstufe |
|---|---|
| keine Messung oder Wasserstand < 0 | UNKNOWN |
| Wasserstand >= kritischer Grenzwert | CRITICAL |
| Wasserstand >= Warn-Grenzwert | WARNING |
| sonst | NORMAL |

Die Grenzwerte sind inklusive: Ein Wasserstand von genau 450 cm bei ST-001 ergibt bereits WARNING.

| Station | Normal | Warnung ab | Kritisch ab |
|---|---|---|---|
| ST-001 Wien Reichsbrücke | 250 cm | 450 cm | 600 cm |
| ST-002 Linz | 300 cm | 550 cm | 700 cm |
| ST-003 Salzburg | 200 cm | 450 cm | 600 cm |
| ST-004 Graz | 150 cm | 300 cm | 400 cm |

### 3.3 Veraltete Messungen
Die aktuelle (effektive) Warnstufe einer Station wird in `getCurrentWarningLevel()` bestimmt. Wenn die letzte Messung älter als 3 Simulationsintervalle ist (3 × 10 s = 30 s), gilt sie als veraltet und die Station bekommt die Warnstufe UNKNOWN.

### 3.4 Alarme
Ein Alarm ist die letzte Messung einer Station, deren effektive Warnstufe WARNING oder CRITICAL ist und die nicht veraltet ist (`getAlerts()`). Es kann nach Fluss und Warnstufe gefiltert werden.

### 3.5 Welche Warnstufe wo verwendet wird
- Filter `warningLevel` bei Stationen und Alarmen: aktuelle effektive Warnstufe der Station (inkl. Veraltet-Regel)
- Filter `warningLevel` bei Messungen und beim Abo: die Warnstufe, die beim Speichern der Messung berechnet wurde

### 3.6 Testbarkeit
Für Tests wird keine steuerbare Uhr benötigt. Eine veraltete Messung kann im Test einfach mit einem alten Zeitstempel gespeichert werden (z.B. vor einer Stunde).

## 4. gRPC-Vertrag (flood_monitor.proto)

### 4.1 Aufbau
Die Datei `src/main/proto/flood_monitor.proto` beschreibt die komplette gRPC-Schnittstelle:

- Enums `WarningLevel` und `StationStatus`
- Daten-Messages `Location`, `Station`, `Measurement`
- eigene Request- und Response-Messages für jede Methode
- Service `FloodMonitorService` mit 6 Methoden

| Methode | Art | Request | Response |
|---|---|---|---|
| ListStations | unary | ListStationsRequest | ListStationsResponse |
| GetStation | unary | GetStationRequest | Station |
| GetLatestMeasurement | unary | GetLatestMeasurementRequest | Measurement |
| ListMeasurements | unary | ListMeasurementsRequest | ListMeasurementsResponse |
| ListAlerts | unary | ListAlertsRequest | ListAlertsResponse |
| SubscribeMeasurements | server streaming | SubscribeMeasurementsRequest | stream Measurement |

Gradle erzeugt daraus beim Build automatisch die Java-Klassen, inklusive `FloodMonitorServiceGrpc` mit den Stubs und der Basisklasse für den Server. Für Python wird `client\generate.bat` neu ausgeführt.

### 4.2 Konventionen
- `syntax = "proto3"` und versioniertes Paket `floodmonitor.v1`
- Feldnamen in snake_case (`station_id`). In Java wird daraus automatisch camelCase (`getStationId()`).
- Enum-Werte haben den Enum-Namen als Präfix (`WARNING_LEVEL_NORMAL`), weil Enum-Werte in Protobuf im ganzen Paket eindeutig sein müssen.
## 5. gRPC-Server

### 5.1 Mapper (GrpcMapper)
Die Klasse `grpcserver/GrpcMapper` wandelt die Domain-Objekte aus dem Paket `model` in die generierten Protobuf-Objekte aus dem Paket `grpc` um. Dadurch bleiben die Domain-Klassen unabhängig von gRPC, und REST verwendet weiterhin die normalen Klassen.

| Domain (Java) | Protobuf |
|---|---|
| `Instant` | `google.protobuf.Timestamp` (Sekunden + Nanosekunden) |
| `WarningLevel.NORMAL` | `WARNING_LEVEL_NORMAL` |
| `WarningLevel.WARNING` | `WARNING_LEVEL_WARNING` |
| `WarningLevel.CRITICAL` | `WARNING_LEVEL_CRITICAL` |
| `WarningLevel.UNKNOWN` | `WARNING_LEVEL_UNKNOWN` |
| `null` (kein Wert) | `..._UNSPECIFIED` |
| `StationStatus.ONLINE` usw. | `STATION_STATUS_ONLINE` usw. |

Bei Filtern vom Client wird `WARNING_LEVEL_UNSPECIFIED` zu `null`, also „kein Filter“. Ein unbekannter Enum-Wert (`UNRECOGNIZED`) führt zu `INVALID_ARGUMENT`.

Problem: Die Klassen `Station`, `Measurement`, `Location`, `WarningLevel` und `StationStatus` gibt es sowohl in `model` als auch in `grpc`. Deshalb werden die Domain-Klassen im Mapper mit dem vollen Paketnamen geschrieben.

### 5.2 Zentrales Fehler-Mapping (GrpcErrorMapper)
Alle Fehler werden an einer Stelle in gRPC-Statuscodes umgewandelt:

| Exception | gRPC-Status |

### 5.3 gRPC-Service (FloodMonitorGrpcService)
Die Klasse `grpcserver/FloodMonitorGrpcService` erbt von der generierten Basisklasse `FloodMonitorServiceGrpc.FloodMonitorServiceImplBase`. Jede Methode macht dasselbe:

1. Request lesen und prüfen
2. dieselbe Methode im `StationService` aufrufen, die auch REST verwendet
3. Ergebnis mit dem `GrpcMapper` umwandeln und mit `onNext()` + `onCompleted()` senden
4. bei einer Exception genau einmal `onError()` mit dem Status vom `GrpcErrorMapper`

Presence wird so ausgewertet:
- `hasIsActive()`: nur dann wird nach aktiv/inaktiv gefiltert
- `hasLimit()`: nicht gesetzt ergibt 100 (gleich wie REST)
- `hasFromTime()` / `hasToTime()`: nur dann wird der Zeitraum eingeschränkt
- leerer String bei `river` und `WARNING_LEVEL_UNSPECIFIED` bedeuten „kein Filter“
- fehlende `station_id` ergibt INVALID_ARGUMENT

Unterschied zu REST: Wenn eine Station noch keine Messung hat, liefert REST `204 No Content`. gRPC hat dafür keinen eigenen Status, deshalb kommt `NOT_FOUND` mit dem Text „Station ... hat noch keine Messung“.

Bei `ListAlerts` ist als Filter nur WARNING oder CRITICAL erlaubt, sonst INVALID_ARGUMENT.

### 5.4 Server-Streaming (SubscribeMeasurements)
Ablauf:
1. **Zuerst prüfen**: `station_id` vorhanden, Station existiert, Warnstufe gültig. Bei einem Fehler kommt sofort `onError()` und es wird gar kein Abo angelegt.
2. **Anmelden** beim `SubscriptionManager`. Ab jetzt landen neue Messungen in der eigenen Warteschlange (kein Replay alter Messungen).
3. **Cancel-Handler** setzen: Wenn der Client abbricht oder seine Deadline abläuft, wird das Abo sofort abgemeldet.
4. **Eigener Sende-Thread**: Er holt alle 500 ms Messungen aus der Warteschlange und sendet sie mit `onNext()`.

Regeln, die damit eingehalten werden:
- Nur der Sende-Thread benutzt den Observer, deshalb gibt es keine gleichzeitigen Aufrufe (serialisierter Zugriff).
- Vor jedem `onNext()` wird `isCancelled()` geprüft.
- Ist die Warteschlange übergelaufen (Client zu langsam), wird einmal `onError(RESOURCE_EXHAUSTED)` gesendet und die Schleife sofort verlassen. Danach wird nichts mehr gesendet.
- `onCompleted()` wird beim Abo nie aufgerufen, weil der Stream endlos ist. Er endet nur durch Abbruch, Deadline, Fehler oder Herunterfahren des Servers. So gibt es nie `onCompleted()` und `onError()` zusammen.
- Im `finally` wird das Abo in jedem Fall abgemeldet, damit keine toten Abos übrig bleiben.

### 5.5 Registrierung und Herunterfahren
In `GrpcServer` wird der Service mit `.addService(floodMonitorGrpcService)` registriert. Beim Beenden wird zuerst `shutdown()` aufgerufen. Da laufende Streams nie von selbst enden, wird nach 3 Sekunden `shutdownNow()` aufgerufen, das alle offenen Aufrufe abbricht.

### 5.6 Problem: UNIMPLEMENTED
Beim ersten Test kam dieser Fehler:

```
status = StatusCode.UNIMPLEMENTED
details = "Method not found: floodmonitor.v1.FloodMonitorService/ListStations"
```

Ursache: Die neue Klasse `FloodMonitorGrpcService` war angelegt, aber `GrpcServer.java` war noch die alte Version ohne `.addService(...)`. Der Server lief also, kannte aber keine Methoden. Nach dem Ersetzen von `GrpcServer.java` und `.\gradlew.bat clean bootRun` hat es funktioniert.

### 5.7 Test
Schnelltest mit Python (der richtige Client folgt in Punkt 6):

```
['ST-001', 'ST-002', 'ST-003', 'ST-004']
```

Unbekannte Station:

```
status = StatusCode.NOT_FOUND
details = "Station ST-999 wurde nicht gefunden"
```

## 6. Python-CLI-Client

### 6.1 Aufbau
Der Client ist `client/flood_client.py`. Er verwendet den mit `generate.bat` erzeugten Python-Code und `argparse` für die Befehle:

| Befehl | gRPC-Methode | Stub |
|---|---|---|
| `stations [--river] [--active true/false] [--level]` | ListStations | blockierend |
| `station ID` | GetStation | blockierend |
| `latest ID` | GetLatestMeasurement | blockierend |
| `history ID [--from] [--to] [--limit] [--level]` | ListMeasurements | blockierend |
| `alerts [--river] [--level]` | ListAlerts | blockierend |
| `subscribe ID [--level] [--count] [--dauer]` | SubscribeMeasurements | asynchron (`grpc.aio`) |

Die Serveradresse kann mit `--server` geändert werden (Standard `localhost:9090`).

### 6.2 Deadlines, Channels und Fehler
- Jeder normale Aufruf hat eine Deadline von 5 Sekunden (`timeout=5`).
- Das Abo hat eine Deadline von standardmäßig 120 Sekunden (`--dauer`), damit es nicht unendlich läuft.
- Pro Programmaufruf wird

## 8. Tests

### 8.1 Aufbau
Die gRPC-Tests sind in `src/test/java/com/example/floodmonitor/FloodMonitorGrpcTest.java`. Sie verwenden die generierten Stubs (blockierend und asynchron) und einen **In-Process-Server** (`InProcessServerBuilder`). Dieser läuft im selben Prozess ohne echten Netzwerk-Port, deshalb sind die Tests schnell und stören keinen laufenden Server.

- Die Simulation ist ausgeschaltet (`simulation.enabled=false`), es gibt also keine zufälligen Daten.
- Vor jedem Test werden alle Messungen gelöscht und feste Testmessungen gespeichert.
- Als steuerbarer Simulator für das Streaming wird `subscriptionManager.publish()` direkt aufgerufen.
- Eine steuerbare Uhr war nicht nötig: Für veraltete Messungen wird einfach ein Zeitstempel von vor einer Stunde verwendet.
- Weil das Abo am Server in einem eigenen Thread angelegt wird, wartet der Test mit `waitFor()` kurz, bis das Abo wirklich registriert ist.

### 8.2 Getestete Fälle

| Anforderung | Test |
|---|---|
| alle Stationen | `listStations_liefertAlleStationen` |
| isActive weggelassen vs. false | `listStations_isActiveWeggelassenIstNichtFalse` |
| vorhandene Station | `getStation_vorhandeneStation` |
| unbekannte Station → NOT_FOUND | `getStation_unbekannteStationGibtNotFound` |
| neueste Messung | `getLatestMeasurement_liefertNeuesteMessung` |
| keine Messung → NOT_FOUND | `getLatestMeasurement_ohneMessungGibtNotFound` |
| Filter nach Zeitraum | `listMeasurements_filtertNachZeitraum` |
| from nach to → INVALID_ARGUMENT | `listMeasurements_fromNachToGibtInvalidArgument` |
| Default-Limit 100, Grenzen 1-1000 | `listMeasurements_defaultLimitUndGrenzen` |
| leere Liste | `listMeasurements_leereListe` |
| NORMAL/WARNING/CRITICAL mit Grenzwerten (449.9 / 450 / 599.9 / 600) | `warnstufen_mitGrenzwerten` |
| Alarme nur WARNING/CRITICAL, Filter | `listAlerts_nurWarningUndCritical` |
| veraltete Messung ist kein Alarm | `listAlerts_veralteteMessungIstKeinAlarm` |
| mehrere gestreamte Messungen | `subscribe_liefertMehrereNeueMessungen` |
| kein Replay alter Messungen | `subscribe_keineAltenMessungen` |
| andere Stationen/Warnstufen ausgeschlossen | `subscribe_andereStationenUndWarnstufenWerdenAusgeschlossen` |
| Abo nach Cancel entfernt | `subscribe_aboWirdNachCancelEntfernt` |
| DEADLINE_EXCEEDED, Abo danach entfernt | `subscribe_deadlineExceeded` |
| Abo auf unbekannte Station → NOT_FOUND, kein Abo angelegt | `subscribe_unbekannteStationGibtNotFound` |
| Mapping behält Zeitstempel (Nanosekunden) und Enums | `mapper_behaeltZeitstempelUndEnums` |

### 8.3 Ergebnis
`.\gradlew.bat test` war erfolgreich: 14 REST-Tests aus GK7.1 und 20 neue gRPC-Tests, alle grün.

## 9. Rückwärtskompatible Vertragsänderung

### 9.1 Änderung
In der Message `Station` wurde ein neues Feld hinzugefügt:

```proto
WarningLevel current_warning_level = 10;
```

Der Server füllt es mit der aktuellen effektiven Warnstufe der Station (`getCurrentWarningLevel()`, inkl. Veraltet-Regel).

### 9.2 Warum das kompatibel ist
- Es wurde nur ein Feld **hinzugefügt**, mit einer **neuen Feldnummer** (10).
- Keine bestehende Feldnummer, kein Typ und kein Name wurde geändert oder gelöscht.
- Alte Clients kennen Feld 10 nicht und überspringen es einfach.
- Neue Clients, die mit einem alten Server sprechen, bekommen den Standardwert 0, also `WARNING_LEVEL_UNSPECIFIED`.

Nicht kompatibel wären zum Beispiel: eine Feldnummer ändern oder wiederverwenden, den Typ eines Feldes ändern oder ein Feld löschen, ohne die Nummer mit `reserved` zu sperren.

### 9.3 Test

**Alter Client (Python-Code noch nicht neu erzeugt) mit neuem Server:** funktioniert ohne Fehler, das neue Feld wird ignoriert.
```
ST-001  Wien Reichsbrücke         Donau    aktiv=ja   status=ONLINE
ST-002  Linz                      Donau    aktiv=ja   status=ONLINE
ST-003  Salzburg                  Salzach  aktiv=ja   status=ONLINE
ST-004  Graz                      Mur      aktiv=nein status=OFFLINE
```

**Neuer Client mit altem Server:** Das ist ungeplant passiert, weil `FloodMonitorGrpcService.java` noch nicht ersetzt war. Der Client stürzt nicht ab, er bekommt nur den Standardwert:
```
ST-001  Wien Reichsbrücke         Donau    aktiv=ja   status=ONLINE   warnstufe=UNSPECIFIED
...
```

**Neuer Client mit neuem Server:**
```
ST-001  Wien Reichsbrücke         Donau    aktiv=ja   status=ONLINE   warnstufe=NORMAL
ST-002  Linz                      Donau    aktiv=ja   status=ONLINE   warnstufe=NORMAL
ST-003  Salzburg                  Salzach  aktiv=ja   status=ONLINE   warnstufe=NORMAL
ST-004  Graz                      Mur      aktiv=nein status=OFFLINE  warnstufe=UNKNOWN
```
ST-004 hat UNKNOWN, weil die Station offline ist und keine Messungen hat.