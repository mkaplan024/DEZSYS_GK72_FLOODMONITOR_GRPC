@echo off
cd /d %~dp0
python -m grpc_tools.protoc -I ../src/main/proto --python_out=. --grpc_python_out=. ../src/main/proto/flood_monitor.proto
echo Python-Code wurde erzeugt