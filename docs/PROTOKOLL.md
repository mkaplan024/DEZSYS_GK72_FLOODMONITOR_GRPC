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