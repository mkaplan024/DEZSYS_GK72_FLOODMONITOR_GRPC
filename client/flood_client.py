"""
Kommandozeilen-Client fuer den Flood Monitor (gRPC)

Beispiele:
  python flood_client.py stations
  python flood_client.py stations --river Donau --active true
  python flood_client.py station ST-001
  python flood_client.py latest ST-001
  python flood_client.py history ST-001 --limit 5
  python flood_client.py alerts
  python flood_client.py subscribe ST-001 --count 3
"""
import argparse
import asyncio
import sys
from datetime import datetime

import grpc
from google.protobuf.timestamp_pb2 import Timestamp

import flood_monitor_pb2 as pb
import flood_monitor_pb2_grpc as rpc

TIMEOUT = 5  # Deadline in Sekunden fuer normale Aufrufe
LEVELS = ["NORMAL", "WARNING", "CRITICAL", "UNKNOWN"]


# ---------- Hilfsfunktionen ----------

def level_name(value):
    return pb.WarningLevel.Name(value).replace("WARNING_LEVEL_", "")


def status_name(value):
    return pb.StationStatus.Name(value).replace("STATION_STATUS_", "")


def to_level(name):
    return pb.WarningLevel.Value("WARNING_LEVEL_" + name)


def format_time(ts):
    return datetime.fromtimestamp(ts.seconds + ts.nanos / 1e9).strftime("%d.%m.%Y %H:%M:%S")


def to_timestamp(text):
    # z.B. 2026-12-15T13:00:00 (lokale Zeit)
    try:
        dt = datetime.fromisoformat(text)
    except ValueError:
        print(f"Ungueltiges Datum: {text} (Format z.B. 2026-12-15T13:00:00)")
        sys.exit(1)
    return Timestamp(seconds=int(dt.timestamp()))


def print_station(s):
    aktiv = "ja" if s.is_active else "nein"
    print(f"{s.id}  {s.name:<25} {s.river:<8} aktiv={aktiv:<4} status={status_name(s.status):<8} "
          f"warnstufe={level_name(s.current_warning_level)}")


def print_measurement(m):
    print(f"{format_time(m.timestamp)}  {m.station_id}  Wasserstand={m.water_level:.1f} cm  "
          f"Regen={m.rainfall:.1f} mm/h  Durchfluss={m.flow_rate:.1f} m3/s  "
          f"Akku={m.battery_level} %  Warnstufe={level_name(m.warning_level)}")


def print_error(error):
    code = error.code()
    details = error.details()
    if code == grpc.StatusCode.UNAVAILABLE:
        print("Fehler: Server nicht erreichbar. Laeuft der Server?")
    elif code == grpc.StatusCode.DEADLINE_EXCEEDED:
        print("Fehler: Zeitlimit (Deadline) abgelaufen")
    elif code == grpc.StatusCode.NOT_FOUND:
        print(f"Nicht gefunden: {details}")
    elif code == grpc.StatusCode.INVALID_ARGUMENT:
        print(f"Ungueltige Eingabe: {details}")
    elif code == grpc.StatusCode.CANCELLED:
        print("Aufruf wurde abgebrochen")
    else:
        print(f"Fehler {code.name}: {details}")


# ---------- Unary-Befehle (blockierender Stub) ----------

def cmd_stations(stub, args):
    request = pb.ListStationsRequest()
    if args.river:
        request.river = args.river
    if args.active is not None:
        request.is_active = (args.active == "true")
    if args.level:
        request.warning_level = to_level(args.level)

    response = stub.ListStations(request, timeout=TIMEOUT)
    if not response.stations:
        print("Keine Stationen gefunden")
    for s in response.stations:
        print_station(s)


def cmd_station(stub, args):
    s = stub.GetStation(pb.GetStationRequest(station_id=args.station_id), timeout=TIMEOUT)
    print(f"ID:         {s.id}")
    print(f"Name:       {s.name}")
    print(f"Fluss:      {s.river}")
    print(f"Ort:        {s.location.latitude}, {s.location.longitude}")
    print(f"Grenzwerte: normal {s.normal_water_level} cm, Warnung ab {s.warning_water_level} cm, "
          f"kritisch ab {s.critical_water_level} cm")
    print(f"Aktiv:      {'ja' if s.is_active else 'nein'}")
    print(f"Status:     {status_name(s.status)}")


def cmd_latest(stub, args):
    m = stub.GetLatestMeasurement(pb.GetLatestMeasurementRequest(station_id=args.station_id), timeout=TIMEOUT)
    print_measurement(m)


def cmd_history(stub, args):
    request = pb.ListMeasurementsRequest(station_id=args.station_id)
    if args.from_time:
        request.from_time.CopyFrom(to_timestamp(args.from_time))
    if args.to_time:
        request.to_time.CopyFrom(to_timestamp(args.to_time))
    if args.limit is not None:
        request.limit = args.limit
    if args.level:
        request.warning_level = to_level(args.level)

    response = stub.ListMeasurements(request, timeout=TIMEOUT)
    if not response.measurements:
        print("Keine Messungen gefunden")
    for m in response.measurements:
        print_measurement(m)


def cmd_alerts(stub, args):
    request = pb.ListAlertsRequest()
    if args.river:
        request.river = args.river
    if args.level:
        request.warning_level = to_level(args.level)

    response = stub.ListAlerts(request, timeout=TIMEOUT)
    if not response.alerts:
        print("Keine aktuellen Alarme")
    for m in response.alerts:
        print_measurement(m)


# ---------- Abo (asynchroner Stub) ----------

async def subscribe(server, args):
    # eigener asynchroner Channel, wird am Ende automatisch geschlossen
    async with grpc.aio.insecure_channel(server) as channel:
        stub = rpc.FloodMonitorServiceStub(channel)
        request = pb.SubscribeMeasurementsRequest(station_id=args.station_id)
        if args.level:
            request.warning_level = to_level(args.level)

        # Deadline: das Abo laeuft hoechstens args.dauer Sekunden
        call = stub.SubscribeMeasurements(request, timeout=args.dauer)
        print(f"Abo fuer {args.station_id} gestartet (max. {args.dauer} s, Abbrechen mit Strg+C)")

        received = 0
        async for m in call:
            print_measurement(m)
            received += 1
            if args.count and received >= args.count:
                call.cancel()  # Client bricht ab, Server meldet das Abo ab
                print(f"{received} Messungen empfangen, Abo vom Client beendet")
                break


# ---------- Hauptprogramm ----------

def main():
    parser = argparse.ArgumentParser(description="Flood Monitor gRPC-Client")
    parser.add_argument("--server", default="localhost:9090", help="Adresse des gRPC-Servers")
    sub = parser.add_subparsers(dest="command", required=True)

    p = sub.add_parser("stations", help="alle Stationen anzeigen")
    p.add_argument("--river", help="z.B. Donau")
    p.add_argument("--active", choices=["true", "false"])
    p.add_argument("--level", choices=LEVELS)

    p = sub.add_parser("station", help="eine Station anzeigen")
    p.add_argument("station_id")

    p = sub.add_parser("latest", help="neueste Messung einer Station")
    p.add_argument("station_id")

    p = sub.add_parser("history", help="historische Messungen einer Station")
    p.add_argument("station_id")
    p.add_argument("--from", dest="from_time", help="z.B. 2026-12-15T13:00:00")
    p.add_argument("--to", dest="to_time", help="z.B. 2026-12-15T14:00:00")
    p.add_argument("--limit", type=int, help="1 bis 1000, Standard 100")
    p.add_argument("--level", choices=LEVELS)

    p = sub.add_parser("alerts", help="aktuelle Alarme")
    p.add_argument("--river")
    p.add_argument("--level", choices=LEVELS)

    p = sub.add_parser("subscribe", help="neue Messungen live empfangen")
    p.add_argument("station_id")
    p.add_argument("--level", choices=LEVELS)
    p.add_argument("--count", type=int, help="nach so vielen Messungen beenden")
    p.add_argument("--dauer", type=int, default=120, help="Deadline in Sekunden (Standard 120)")

    args = parser.parse_args()

    try:
        if args.command == "subscribe":
            asyncio.run(subscribe(args.server, args))
        else:
            # ein Channel fuer den ganzen Aufruf, wird mit "with" sauber geschlossen
            with grpc.insecure_channel(args.server) as channel:
                stub = rpc.FloodMonitorServiceStub(channel)
                commands = {
                    "stations": cmd_stations,
                    "station": cmd_station,
                    "latest": cmd_latest,
                    "history": cmd_history,
                    "alerts": cmd_alerts,
                }
                commands[args.command](stub, args)
    except grpc.RpcError as e:
        print_error(e)
        sys.exit(1)
    except KeyboardInterrupt:
        print("\nMit Strg+C beendet")


if __name__ == "__main__":
    main()