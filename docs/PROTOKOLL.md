# Protokoll GK7.2 – Flood Monitor mit gRPC

Name: Mahir Kaplan
Datum: 15.12.2026
Repository: https://github.com/mkaplan024/DEZSYS_GK72_FLOODMONITOR_GRPC

Die Aufgabe baut auf GK7.1 auf. Dort habe ich eine REST-Schnittstelle für einen Hochwasser-Monitor gemacht. Jetzt kommt eine gRPC-Schnittstelle dazu (Server in Java, Client in Python). REST bleibt weiter bestehen und beide verwenden dieselbe Logik und dieselben Daten.

---

## 1. Projekt vorbereiten

### 1.1 Neues Repository
Ich habe auf GitHub das neue Repository `DEZSYS_GK72_FLOODMONITOR_GRPC` erstellt. Dann habe ich mein GK7.1-Projekt geklont und die Remote-URL auf das neue Repository geändert, damit ich nicht im alten Repo weiterarbeite.

```
git clone https://github.com/mkaplan024/DEZSYS_GK71_FLOODMONITOR_REST.git DEZSYS_GK72_FLOODMONITOR_GRPC
cd DEZSYS_GK72_FLOODMONITOR_GRPC
git remote set-url origin https://github.com/mkaplan024/DEZSYS_GK72_FLOODMONITOR_GRPC.git
git push -u origin main
```

Problem: Beim ersten Mal habe ich `git clone` ohne Ordnernamen gemacht. Dann kam `destination path already exists`, weil es den Ordner vom alten Projekt schon gab. Mit dem neuen Ordnernamen am Ende hat es funktioniert.

Problem 2: Ich habe den `git remote set-url` Befehl über mehrere Zeilen eingefügt. PowerShell hat dann die URL als eigenen Befehl gesehen. In einer Zeile hat es funktioniert.

### 1.2 gRPC und Protobuf in Gradle
In der `build.gradle` habe ich das Protobuf-Plugin und die gRPC-Bibliotheken eingetragen:

| Was | Version | Wofür |
|---|---|---|
| `com.google.protobuf` (Plugin) | 0.9.4 | erzeugt Java-Code aus der proto-Datei |
| protoc | 3.25.5 | Protobuf-Compiler |
| grpc-protobuf, grpc-stub, grpc-netty-shaded | 1.68.1 | gRPC für Java |
| annotations-api | 6.0.53 | wird vom generierten Code gebraucht |
| grpc-inprocess, grpc-testing | 1.68.1 | nur für Tests |

Der Vorteil ist, dass man protoc nicht selber ausführen muss. Bei `.\gradlew.bat clean build` wird der Code automatisch erzeugt, und zwar in `build/generated/source/proto/main/`. Dieser Code kommt nicht ins Git, weil `build/` in der `.gitignore` steht.

![Automatisch erzeugte Klassen](screenshots/generierter-code.png)

### 1.3 gRPC-Server starten
Ich habe die Klasse `grpcserver/GrpcServer` gemacht. Sie startet den gRPC-Server zusammen mit Spring Boot (`@PostConstruct`) und stoppt ihn beim Beenden (`@PreDestroy`). Der Port steht in der `application.properties`:

```
grpc.port=9090
```

In den Tests verwende ich `grpc.port=0`, dann nimmt er einen freien Port und es gibt keinen Konflikt, falls der Server schon läuft.

Problem: Die Ausgabe „läuft“ wurde in PowerShell als „lõuft“ angezeigt (Umlaut-Problem). Ich habe es auf „laeuft“ geändert.

### 1.4 Python-Client vorbereiten
Im Ordner `client` habe ich gemacht:
- `requirements.txt` mit `grpcio` und `grpcio-tools`
- `generate.bat`, die den Python-Code aus der proto-Datei erzeugt

```
cd client
pip install -r requirements.txt
.\generate.bat
```

Die erzeugten Dateien (`*_pb2.py`, `*_pb2_grpc.py`) stehen in der `.gitignore`, weil man sie jederzeit neu erzeugen kann.

Problem: Ich habe `GrpcServer.java` zuerst im falschen Ordner angelegt (`src/main/java/grpcserver`). Nach dem Verschieben in `com/example/floodmonitor/grpcserver` ist der gRPC-Server beim Start nicht mehr gestartet. Der Grund war, dass Gradle nur die Änderungen kompiliert hat und die verschobene Klasse gefehlt hat. Mit `.\gradlew.bat clean bootRun` hat es wieder funktioniert.

---

## 2. Simulation erweitern (Abos)

Die Simulation aus GK7.1 soll neue Messungen jetzt auch an gRPC-Abonnenten schicken. Ich habe keinen zweiten Simulator gemacht, sondern die bestehende Simulation erweitert.

Neue Klassen im Paket `service`:
- `MeasurementSubscription`: ein Abo mit `stationId` und optional einer Warnstufe. Jedes Abo hat eine eigene Warteschlange (`ArrayBlockingQueue`) mit maximal 100 Messungen.
- `SubscriptionManager`: verwaltet alle Abos in einer `CopyOnWriteArrayList`. Mit `publish()` wird eine neue Messung an alle passenden Abos gegeben.

Im `SimulationService` wird nach `measurementRepository.save(measurement)` noch `subscriptionManager.publish(measurement)` aufgerufen.

Wichtige Entscheidungen:
- Kein Replay: Ein Abo bekommt nur Messungen, die nach dem Anmelden kommen, keine alten.
- Begrenzter Puffer: Wenn ein Client zu langsam liest und die 100 Plätze voll sind, wird ein Überlauf-Flag gesetzt und der Stream wird mit `RESOURCE_EXHAUSTED` beendet. So kann der Speicher nicht unendlich wachsen.
- Threads: Die Simulation läuft in einem anderen Thread als die gRPC-Aufrufe. Deshalb verwende ich `CopyOnWriteArrayList` und `ArrayBlockingQueue`, die sind thread-sicher.

Nach der Änderung liefen alle alten Tests weiter und die Simulation hat normal Messungen erzeugt.

---

## 3. Warnstufen und Alarme

Die Berechnung der Warnstufe war schon in GK7.1 im `StationService` und passt auch für diese Aufgabe. Ich musste nichts ändern. REST und gRPC verwenden dieselben Methoden.

Regeln (`calculateWarningLevel()`):

| Bedingung | Warnstufe |
|---|---|
| keine Messung oder Wasserstand < 0 | UNKNOWN |
| Wasserstand >= kritischer Grenzwert | CRITICAL |
| Wasserstand >= Warn-Grenzwert | WARNING |
| sonst | NORMAL |

Die Grenzen zählen schon mit, also bei ST-001 ist genau 450 cm schon WARNING.

| Station | Normal | Warnung ab | Kritisch ab |
|---|---|---|---|
| ST-001 Wien Reichsbrücke | 250 cm | 450 cm | 600 cm |
| ST-002 Linz | 300 cm | 550 cm | 700 cm |
| ST-003 Salzburg | 200 cm | 450 cm | 600 cm |
| ST-004 Graz | 150 cm | 300 cm | 400 cm |

Veraltet: Wenn die letzte Messung älter als 3 Intervalle ist (3 x 10 s = 30 s), bekommt die Station UNKNOWN (`getCurrentWarningLevel()`).

Alarm: Ein Alarm ist die letzte Messung einer Station, wenn die aktuelle Warnstufe WARNING oder CRITICAL ist und die Messung nicht veraltet ist (`getAlerts()`).

Beim Filter `warningLevel` von Stationen und Alarmen wird die aktuelle Warnstufe verwendet. Bei Messungen und beim Abo wird die Warnstufe verwendet, die beim Speichern der Messung berechnet wurde.

---

## 4. gRPC-Vertrag (flood_monitor.proto)

Die Datei `src/main/proto/flood_monitor.proto` beschreibt die ganze gRPC-Schnittstelle. Sie ist gleichzeitig die API-Dokumentation, weil dort alle Methoden, Felder und Einheiten mit Kommentaren stehen.

| Methode | Art | Rückgabe |
|---|---|---|
| ListStations | unary | ListStationsResponse |
| GetStation | unary | Station |
| GetLatestMeasurement | unary | Measurement |
| ListMeasurements | unary | ListMeasurementsResponse |
| ListAlerts | unary | ListAlertsResponse |
| SubscribeMeasurements | server streaming | stream Measurement |

Konventionen, an die ich mich gehalten habe:
- `proto3` und Paket mit Version: `floodmonitor.v1`
- Feldnamen in snake_case (`station_id`), in Java wird daraus automatisch `getStationId()`
- Enum-Werte mit Präfix (`WARNING_LEVEL_NORMAL`), weil Enum-Namen im ganzen Paket eindeutig sein müssen
- Wert 0 ist immer `..._UNSPECIFIED` und heißt „nicht gesetzt“ bzw. bei Filtern „kein Filter“
- Zeit als `google.protobuf.Timestamp`
- Einheiten als Kommentar (cm, m3/s, mm/h, °C, %)

Presence: In proto3 ist ein normales `bool` einfach `false`, wenn es fehlt. Beim Filter `is_active` muss man aber unterscheiden können zwischen „nicht filtern“ und „nur inaktive“. Deshalb habe ich `optional bool is_active` verwendet, dann gibt es `hasIsActive()`. Genauso bei `optional int32 limit`: Wenn es fehlt, nehme ich 100, und wenn jemand 0 schickt, ist das ein Fehler. `from_time` und `to_time` sind Messages (Timestamp), die haben automatisch Presence.

Test in Python:

![Optional-Feld](screenshots/optional-feld.png)

```
is_active gesetzt: False
is_active gesetzt: True Wert: False
```

Ich habe `from_time`/`to_time` statt `from`/`to` genommen, weil `from` in Python ein reserviertes Wort ist.

---

## 5. gRPC-Server

### 5.1 Mapper
`grpcserver/GrpcMapper` wandelt die Klassen aus `model` in die generierten Protobuf-Klassen um und zurück:
- `Instant` ↔ `Timestamp` (Sekunden und Nanosekunden)
- `WarningLevel.NORMAL` ↔ `WARNING_LEVEL_NORMAL` usw.
- `StationStatus.ONLINE` ↔ `STATION_STATUS_ONLINE` usw.
- `null` → `..._UNSPECIFIED`, und bei Filtern `UNSPECIFIED` → `null` (kein Filter)
- ein unbekannter Enum-Wert (`UNRECOGNIZED`) gibt INVALID_ARGUMENT

Kleines Problem: `Station`, `Measurement` usw. gibt es zweimal (in `model` und in `grpc`). Deshalb schreibe ich bei den model-Klassen den ganzen Paketnamen dazu.

### 5.2 Fehler-Mapping
Alle Fehler werden zentral in `grpcserver/GrpcErrorMapper` umgewandelt:

| Exception | gRPC-Status |
|---|---|
| StationNotFoundException | NOT_FOUND |
| IllegalArgumentException | INVALID_ARGUMENT |
| StatusRuntimeException | bleibt so |
| alles andere | INTERNAL („Interner Serverfehler“) |

Der Client bekommt nie einen Stacktrace. DEADLINE_EXCEEDED, CANCELLED und UNAVAILABLE kommen von gRPC selbst.

### 5.3 Service
`grpcserver/FloodMonitorGrpcService` erbt von der generierten Klasse `FloodMonitorServiceImplBase`. Jede Methode liest den Request, ruft den `StationService` auf (derselbe wie bei REST), wandelt das Ergebnis mit dem Mapper um und schickt es mit `onNext()` und `onCompleted()`. Bei einem Fehler wird genau einmal `onError()` aufgerufen.

Unterschied zu REST: Wenn eine Station noch keine Messung hat, gibt REST `204 No Content`. Bei gRPC gibt es das nicht, deshalb kommt `NOT_FOUND`.

### 5.4 Streaming
So funktioniert `SubscribeMeasurements`:
1. Zuerst wird alles geprüft (station_id, Station existiert, Warnstufe). Bei einem Fehler kommt sofort `onError()` und es wird kein Abo angelegt.
2. Dann wird das Abo beim `SubscriptionManager` angemeldet.
3. Es wird ein Cancel-Handler gesetzt. Wenn der Client abbricht oder die Deadline abläuft, wird das Abo sofort abgemeldet.
4. Ein eigener Thread holt alle 500 ms die Messungen aus der Warteschlange und schickt sie.

Dabei achte ich auf:
- Nur der eine Thread verwendet den Observer, also gibt es keine gleichzeitigen Aufrufe.
- Vor jedem `onNext()` wird `isCancelled()` geprüft.
- Bei Überlauf kommt einmal `onError(RESOURCE_EXHAUSTED)` und danach wird nichts mehr geschickt.
- `onCompleted()` gibt es beim Abo nicht, weil der Stream endlos ist. Er endet nur durch Abbruch, Deadline, Fehler oder Server-Stopp.
- Im `finally` wird das Abo immer entfernt.

Beim Beenden ruft `GrpcServer` zuerst `shutdown()` auf und nach 3 Sekunden `shutdownNow()`, weil die Streams sonst nie fertig werden.

### 5.5 Problem: UNIMPLEMENTED
Beim ersten Test kam:

```
status = StatusCode.UNIMPLEMENTED
details = "Method not found: floodmonitor.v1.FloodMonitorService/ListStations"
```

Ich hatte die neue Klasse `FloodMonitorGrpcService` gemacht, aber `GrpcServer.java` noch nicht ersetzt. Dort hat `.addService(...)` gefehlt, also hat der Server die Methoden nicht gekannt. Nach dem Ersetzen hat es funktioniert:

```
['ST-001', 'ST-002', 'ST-003', 'ST-004']
```

Und bei einer unbekannten Station:

```
status = StatusCode.NOT_FOUND
details = "Station ST-999 wurde nicht gefunden"
```

---

## 6. Python-Client

Der Client ist `client/flood_client.py`. Für die normalen Aufrufe verwende ich den blockierenden Stub, für das Abo den asynchronen Stub (`grpc.aio`).

| Befehl | gRPC-Methode |
|---|---|
| `stations [--river] [--active true/false] [--level]` | ListStations |
| `station ID` | GetStation |
| `latest ID` | GetLatestMeasurement |
| `history ID [--from] [--to] [--limit] [--level]` | ListMeasurements |
| `alerts [--river] [--level]` | ListAlerts |
| `subscribe ID [--level] [--count] [--dauer]` | SubscribeMeasurements |

- Jeder normale Aufruf hat eine Deadline von 5 Sekunden.
- Das Abo hat standardmäßig 120 Sekunden Deadline (`--dauer`).
- Pro Aufruf gibt es einen Channel, der am Ende mit `with` geschlossen wird.
- Abbrechen geht mit `--count` (nach N Messungen) oder mit Strg+C. Der Server läuft dabei weiter.
- Fehler werden als kurze Meldung ausgegeben statt als Traceback.

### Normale Aufrufe

![Client unary](screenshots/client-unary.png)

```
> python flood_client.py stations
ST-001  Wien Reichsbrücke         Donau    aktiv=ja   status=ONLINE
ST-002  Linz                      Donau    aktiv=ja   status=ONLINE
ST-003  Salzburg                  Salzach  aktiv=ja   status=ONLINE
ST-004  Graz                      Mur      aktiv=nein status=OFFLINE

> python flood_client.py stations --active false
ST-004  Graz                      Mur      aktiv=nein status=OFFLINE

> python flood_client.py station ST-001
ID:         ST-001
Name:       Wien Reichsbrücke
Fluss:      Donau
Ort:        48.229, 16.412
Grenzwerte: normal 250.0 cm, Warnung ab 450.0 cm, kritisch ab 600.0 cm
Aktiv:      ja
Status:     ONLINE

> python flood_client.py latest ST-001
15.12.2026 13:26:27  ST-001  Wasserstand=295.3 cm  Regen=6.3 mm/h  Durchfluss=738.3 m3/s  Akku=67 %  Warnstufe=NORMAL

> python flood_client.py history ST-001 --limit 3
15.12.2026 13:26:37  ST-001  Wasserstand=298.8 cm  Regen=7.7 mm/h  Durchfluss=747.1 m3/s  Akku=66 %  Warnstufe=NORMAL
15.12.2026 13:26:27  ST-001  Wasserstand=295.3 cm  Regen=6.3 mm/h  Durchfluss=738.3 m3/s  Akku=67 %  Warnstufe=NORMAL
15.12.2026 13:26:17  ST-001  Wasserstand=291.3 cm  Regen=5.3 mm/h  Durchfluss=728.3 m3/s  Akku=67 %  Warnstufe=NORMAL

> python flood_client.py alerts
15.12.2026 13:39:37  ST-003  Wasserstand=570.1 cm  Regen=19.6 mm/h  Durchfluss=1425.3 m3/s  Akku=14 %  Warnstufe=WARNING
```

### Fehler

![Client Fehler](screenshots/client-fehler.png)

```
> python flood_client.py station ST-999
Nicht gefunden: Station ST-999 wurde nicht gefunden

> python flood_client.py history ST-001 --limit 0
Ungueltige Eingabe: limit muss mindestens 1 sein

> python flood_client.py history ST-001 --from 2026-12-15T14:00:00 --to 2026-12-15T13:00:00
Ungueltige Eingabe: Ungültiger Zeitraum: from darf nicht nach to liegen

> python flood_client.py stations      (Server gestoppt)
Fehler: Server nicht erreichbar. Laeuft der Server?
```

### Abo

![Client Abo](screenshots/client-abo-client.png)

```
> python flood_client.py subscribe ST-001 --count 3
Abo fuer ST-001 gestartet (max. 120 s, Abbrechen mit Strg+C)
15.12.2026 13:30:16  ST-001  Wasserstand=454.2 cm  Regen=17.6 mm/h  Durchfluss=1135.5 m3/s  Akku=55 %  Warnstufe=WARNING
15.12.2026 13:30:27  ST-001  Wasserstand=454.6 cm  Regen=14.8 mm/h  Durchfluss=1136.4 m3/s  Akku=55 %  Warnstufe=WARNING
15.12.2026 13:30:37  ST-001  Wasserstand=456.3 cm  Regen=13.9 mm/h  Durchfluss=1140.7 m3/s  Akku=54 %  Warnstufe=WARNING
3 Messungen empfangen, Abo vom Client beendet
```

Am Server sieht man, dass das Abo danach entfernt wird:

![Server Abo](screenshots/client-abo-server.png)

```
Neues Abo fuer ST-001 (aktive Abos: 1)
...
Abo fuer ST-001 beendet (aktive Abos: 0)
```

Abo mit Filter:

```
> python flood_client.py subscribe ST-002 --level NORMAL --count 2
Abo fuer ST-002 gestartet (max. 120 s, Abbrechen mit Strg+C)
15.12.2026 13:37:17  ST-002  Wasserstand=426.1 cm  Regen=5.5 mm/h  Durchfluss=1065.4 m3/s  Akku=38 %  Warnstufe=NORMAL
15.12.2026 13:37:27  ST-002  Wasserstand=426.5 cm  Regen=6.8 mm/h  Durchfluss=1066.3 m3/s  Akku=38 %  Warnstufe=NORMAL
2 Messungen empfangen, Abo vom Client beendet
```

Filter ohne Treffer, dann läuft die Deadline ab:

```
> python flood_client.py subscribe ST-002 --level CRITICAL --dauer 15
Abo fuer ST-002 gestartet (max. 15 s, Abbrechen mit Strg+C)
Fehler: Zeitlimit (Deadline) abgelaufen
```

Abbruch mit Strg+C, der Server läuft weiter:

```
> python flood_client.py subscribe ST-003
Abo fuer ST-003 gestartet (max. 120 s, Abbrechen mit Strg+C)
15.12.2026 13:38:47  ST-003  Wasserstand=589.7 cm  Regen=21.7 mm/h  Durchfluss=1474.2 m3/s  Akku=17 %  Warnstufe=WARNING
15.12.2026 13:38:57  ST-003  Wasserstand=587.1 cm  Regen=19.0 mm/h  Durchfluss=1467.7 m3/s  Akku=16 %  Warnstufe=WARNING

Mit Strg+C beendet

> python flood_client.py latest ST-003
15.12.2026 13:39:06  ST-003  Wasserstand=581.4 cm  Regen=19.4 mm/h  Durchfluss=1453.5 m3/s  Akku=16 %  Warnstufe=WARNING
```

---

## 7. Architektur

REST und gRPC sind nur zwei Eingänge, die Logik und die Daten gibt es nur einmal.

```
Browser / Webclient                 Python-Client
   | REST, Port 8080                   | gRPC, Port 9090
StationController               FloodMonitorGrpcService (+ Mapper, ErrorMapper)
        \                              /
         ------> StationService <------
                       |
      StationRepository / MeasurementRepository
                       ^
               SimulationService --publish--> SubscriptionManager --> Abo-Queue --> Stream
```

| Teil | Wo |
|---|---|
| Domain | `model` |
| Repository | `repository` |
| Logik | `service` (StationService, SimulationService, SubscriptionManager) |
| Vertrag | `src/main/proto/flood_monitor.proto` |
| generierter Code | Paket `grpc` in `build/` (nicht im Git) |
| Mapper | `grpcserver/GrpcMapper` |
| gRPC-Service und Server | `grpcserver/FloodMonitorGrpcService`, `grpcserver/GrpcServer` |
| Fehlerbehandlung | `grpcserver/GrpcErrorMapper` |
| REST aus GK7.1 | `controller`, `exception`, `security` |
| Client | `client/flood_client.py` |

Datenmodell:
- Station: id, name, river, location (latitude, longitude), normal-/warning-/criticalWaterLevel in cm, active, status, bei gRPC zusätzlich currentWarningLevel
- Measurement: stationId, timestamp, waterLevel (cm), flowRate (m3/s), rainfall (mm/h), temperature (°C), batteryLevel (%), status, warningLevel

### Vergleich REST und gRPC

| | REST | gRPC |
|---|---|---|
| Vertrag | OpenAPI, aus dem Code erzeugt | proto-Datei, Code wird daraus erzeugt |
| Format | JSON / XML (Text) | Protobuf (binär) |
| Transport | HTTP/1.1 | HTTP/2 |
| Live-Daten | nur durch ständiges Abfragen | Server-Streaming |
| Fehler | HTTP-Status (400, 404, 204) | gRPC-Status (INVALID_ARGUMENT, NOT_FOUND) |
| Browser | direkt aufrufbar | braucht einen gRPC-Client |
| Absicherung | API-Key | hier keine (war optional) |

Mein Eindruck: REST ist einfacher zum Ausprobieren, weil man es im Browser aufrufen kann. gRPC ist besser für Live-Daten, weil der Server die Messungen selbst schicken kann, und durch die proto-Datei passen Client und Server immer zusammen.

---

## 8. Tests

Die gRPC-Tests sind in `src/test/java/com/example/floodmonitor/FloodMonitorGrpcTest.java`. Sie verwenden die generierten Stubs und einen In-Process-Server, der ohne echten Port im selben Programm läuft.

- Simulation ist aus, die Testdaten speichere ich selbst.
- Für das Streaming rufe ich `subscriptionManager.publish()` direkt auf, damit kann ich steuern, wann eine Messung kommt.
- Eine steuerbare Uhr brauchte ich nicht, für veraltete Messungen nehme ich einfach einen Zeitstempel von vor einer Stunde.

Getestet wird:
- alle Stationen, vorhandene Station, unbekannte Station → NOT_FOUND
- `is_active` weggelassen (4 Stationen) vs. `false` (nur ST-004)
- neueste Messung, keine Messung → NOT_FOUND
- Filter nach Zeitraum, from nach to → INVALID_ARGUMENT
- Default-Limit 100, Limit 1000 erlaubt, 0 und 1001 → INVALID_ARGUMENT
- leere Liste
- Warnstufen an den Grenzen: 449.9 NORMAL, 450 WARNING, 599.9 WARNING, 600 CRITICAL
- Alarme nur WARNING/CRITICAL, veraltete Messung ist kein Alarm
- Abo bekommt mehrere Messungen, keine alten Messungen
- andere Stationen und Warnstufen werden beim Abo ausgeschlossen
- Abo wird nach Cancel entfernt, DEADLINE_EXCEEDED, Abo auf unbekannte Station → NOT_FOUND
- Mapper behält Zeitstempel (auf die Nanosekunde) und Enums

Ergebnis: `.\gradlew.bat test` war erfolgreich, 14 REST-Tests aus GK7.1 und 20 neue gRPC-Tests.

---

## 9. Rückwärtskompatible Vertragsänderung

Ich habe in `Station` ein neues Feld dazugegeben:

```
WarningLevel current_warning_level = 10;
```

Das ist kompatibel, weil nur ein Feld mit einer neuen Nummer dazukommt und nichts geändert oder gelöscht wird. Alte Clients kennen Feld 10 nicht und ignorieren es. Neue Clients bekommen von einem alten Server einfach den Standardwert 0 (UNSPECIFIED).

Alter Client (Python-Code nicht neu erzeugt) mit neuem Server, funktioniert ohne Fehler:

```
ST-001  Wien Reichsbrücke         Donau    aktiv=ja   status=ONLINE
ST-002  Linz                      Donau    aktiv=ja   status=ONLINE
ST-003  Salzburg                  Salzach  aktiv=ja   status=ONLINE
ST-004  Graz                      Mur      aktiv=nein status=OFFLINE
```

Neuer Client mit altem Server. Das ist mir unabsichtlich passiert, weil ich `FloodMonitorGrpcService.java` noch nicht ersetzt hatte. Es gab aber keinen Fehler, nur den Standardwert:

```
ST-001  Wien Reichsbrücke         Donau    aktiv=ja   status=ONLINE   warnstufe=UNSPECIFIED
```

Neuer Client mit neuem Server:

```
ST-001  Wien Reichsbrücke         Donau    aktiv=ja   status=ONLINE   warnstufe=NORMAL
ST-002  Linz                      Donau    aktiv=ja   status=ONLINE   warnstufe=NORMAL
ST-003  Salzburg                  Salzach  aktiv=ja   status=ONLINE   warnstufe=NORMAL
ST-004  Graz                      Mur      aktiv=nein status=OFFLINE  warnstufe=UNKNOWN
```

Nicht kompatibel wäre: eine Feldnummer ändern oder wiederverwenden, den Typ ändern oder ein Feld löschen, ohne die Nummer mit `reserved` zu sperren.

---

## 10. Verwendung von KI

Beispiele:
- "Erstell mir die .md Datei"
- "Ich habe Fehler im Code und komme nicht weiter"
- "Ich verstehe nicht was hier von mir verlangt wird"
- "Erstelle mir die README"

---

## 11. Reflexion

Am Anfang war das Einrichten von gRPC in Gradle neu für mich, aber es war dann einfacher als gedacht, weil der Code automatisch erzeugt wird. Die meisten Probleme hatte ich nicht mit gRPC selbst, sondern mit Kleinigkeiten: Dateien im falschen Ordner, eine Datei, die ich vergessen habe zu ersetzen (UNIMPLEMENTED), und Gradle, das ohne `clean` alte Klassen verwendet hat. Daraus habe ich gelernt, bei komischen Fehlern zuerst zu prüfen, ob wirklich der neue Code läuft.

Gut gefallen hat mir das Streaming, weil man live sieht, wie die Messungen ankommen, und mit Strg+C abbrechen kann, ohne dass der Server stoppt. Schwieriger zu verstehen waren die Regeln beim Streaming (nicht nach onError noch etwas senden, Abo nach Abbruch entfernen, begrenzter Puffer).

Durch die Vertragsänderung habe ich verstanden, warum Feldnummern in Protobuf so wichtig sind. Ein alter Client funktioniert noch, wenn man nur neue Felder dazugibt.