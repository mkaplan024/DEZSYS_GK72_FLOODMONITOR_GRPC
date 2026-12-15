# DEZSYS_GK72_FLOODMONITOR_GRPC

Hochwasser-Monitor mit REST (aus GK7.1) und gRPC (neu). Der Server ist in Java mit Spring Boot, der gRPC-Client in Python.

Ausführliche Dokumentation: [docs/PROTOKOLL.md](docs/PROTOKOLL.md)

## Voraussetzungen
- Java 17
- Python 3 mit pip

## Konfiguration
`src/main/resources/application.properties`:

```
server.port=8080
grpc.port=9090
simulation.interval=10000
simulation.enabled=true
api.key=<dein-api-key>
```

`grpc.port` ist der Port für gRPC (Standard 9090). `api.key` wird nur für REST gebraucht.

## Server starten

```
.\gradlew.bat clean build
.\gradlew.bat bootRun
```

Der Java-Code aus der proto-Datei wird beim Build automatisch erzeugt, protoc muss man nicht selbst ausführen.

## Client starten

```
cd client
pip install -r requirements.txt
.\generate.bat
```

Beispiele:

```
python flood_client.py stations
python flood_client.py stations --active false
python flood_client.py station ST-001
python flood_client.py latest ST-001
python flood_client.py history ST-001 --limit 5
python flood_client.py alerts
python flood_client.py subscribe ST-001 --count 3
```

Mit `--server host:port` kann man einen anderen Server angeben.

## Tests

```
.\gradlew.bat test
```

## API
Die gRPC-Schnittstelle ist in [src/main/proto/flood_monitor.proto](src/main/proto/flood_monitor.proto) beschrieben. Die REST-Schnittstelle aus GK7.1 ist in [docs/openapi.yaml](docs/openapi.yaml).