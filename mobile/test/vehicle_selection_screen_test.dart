import 'dart:convert';

import 'package:camera/camera.dart';
import 'package:flutter/material.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:truck_dashboard/screens/qr_scanner_screen.dart';
import 'package:truck_dashboard/screens/start_trip_evidence_screen.dart';
import 'package:truck_dashboard/screens/vehicle_selection_screen.dart';
import 'package:truck_dashboard/services/api_service.dart';

void main() {
  testWidgets('going back after a scan releases the truck without an error', (
    tester,
  ) async {
    FlutterSecureStorage.setMockInitialValues({});
    var released = false;
    http.Response reply(Object body) => http.Response(jsonEncode(body), 200);
    final client = MockClient((request) async {
      final path = request.url.path;
      if (path.endsWith('/login')) {
        return reply({'success': true, 'accessToken': 'test', 'role': 'DRIVER'});
      }
      if (path.endsWith('/vehicles')) {
        return reply([
          {'vehicleId': 1, 'registrationNumber': 'WB-1', 'status': 'ACTIVE'},
        ]);
      }
      if (path.endsWith('/active')) return reply([]);
      if (path.endsWith('/qr')) {
        return reply({
          'assignmentId': 5,
          'vehicle': {'vehicleId': 1},
          'driver': {'driverId': 2},
        });
      }
      if (path.endsWith('/release')) released = true;
      return reply({});
    });

    await http.runWithClient(() async {
      await FleetApiService().login(username: 'driver', password: 'test');
      await tester.pumpWidget(
        const MaterialApp(
          home: VehicleSelectionScreen(
            camera: CameraDescription(
              name: 'test',
              lensDirection: CameraLensDirection.back,
              sensorOrientation: 0,
            ),
            driverId: 2,
          ),
        ),
      );
      await tester.pumpAndSettle();
      await tester.tap(find.text('Scan vehicle QR'));
      await tester.pumpAndSettle();
      Navigator.of(tester.element(find.byType(QrScannerScreen))).pop('QR-1');
      await tester.pumpAndSettle();
      Navigator.of(tester.element(find.byType(StartTripEvidenceScreen))).pop();
      await tester.pumpAndSettle();
    }, () => client);

    expect(released, isTrue);
    expect(find.byType(SnackBar), findsNothing);
    expect(find.text('FREE'), findsOneWidget);
  });
}
