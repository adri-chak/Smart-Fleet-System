import 'package:flutter/material.dart';

import '../../services/api_service.dart';
import 'admin_data.dart';
import 'admin_widgets.dart';

class AssignmentHistoryScreen extends StatefulWidget {
  const AssignmentHistoryScreen({super.key});

  @override
  State<AssignmentHistoryScreen> createState() => _AssignmentHistoryScreenState();
}

class _AssignmentHistoryScreenState extends State<AssignmentHistoryScreen> {
  // Trip #1 is local inspection data. Keep it in the database (including its
  // GPS records), but omit it from this Admin history screen.
  static const Set<int> _hiddenLocalInspectionTripIds = {1};

  late Future<List<FleetTrip>> _history;
  late Future<List<Map<String, dynamic>>> _active;

  @override
  void initState() {
    super.initState();
    _load();
  }

  void _load() {
    _history = ApiService.getTripHistory();
    _active = ApiService.getActiveAssignments();
    // Errors are shown by the FutureBuilder in _trucksInUse.
    _active.ignore();
  }

  Future<void> _release(Map<String, dynamic> held) async {
    final assignmentId = held['assignmentId'];
    if (assignmentId is! num) return;
    final tripId = held['tripId'];
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (dialogContext) => AlertDialog(
        title: Text('Release ${held['registrationNumber']}?'),
        content: Text(
          'Trip #$tripId by ${held['driverName']} will be cancelled. This cannot be undone.',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(dialogContext, false),
            child: const Text('Keep'),
          ),
          TextButton(
            onPressed: () => Navigator.pop(dialogContext, true),
            child: const Text('Release truck'),
          ),
        ],
      ),
    );
    if (confirmed != true) return;
    try {
      await ApiService.forceReleaseAssignment(assignmentId.toInt());
    } catch (error) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('Could not release the truck: $error')),
      );
    }
    if (mounted) setState(_load);
  }

  Widget _trucksInUse() => FutureBuilder<List<Map<String, dynamic>>>(
    future: _active,
    builder: (context, snapshot) {
      if (snapshot.hasError) return adminEmpty(snapshot.error.toString());
      if (!snapshot.hasData) return adminEmpty('Loading…');
      final active = snapshot.data!;
      if (active.isEmpty) return adminEmpty('All trucks are free');
      return Column(
        children: [
          for (final held in active)
            adminCard(
              child: ListTile(
                contentPadding: EdgeInsets.zero,
                title: Text('${held['registrationNumber']}'),
                subtitle: Text(
                  [
                    'Driver: ${held['driverName']}',
                    'Since: ${_formatDate(held['assignedAt']?.toString())}',
                    'Trip #${held['tripId']}: ${_statusLabel(held['tripStatus']?.toString() ?? '')}',
                  ].join('\n'),
                ),
                trailing: TextButton(
                  onPressed: () => _release(held),
                  child: const Text('Release'),
                ),
              ),
            ),
        ],
      );
    },
  );

  Future<void> _refresh() async {
    setState(_load);
    try {
      await _history;
    } catch (_) {
      // The FutureBuilder below displays the request error and retry action.
    }
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    backgroundColor: FleetColors.canvas,
    appBar: adminAppBar(
      'Assignment History',
      actions: [
        IconButton(
          tooltip: 'Refresh trip history',
          onPressed: _refresh,
          icon: const Icon(Icons.refresh),
        ),
      ],
    ),
    body: FutureBuilder<List<FleetTrip>>(
      future: _history,
      builder: (context, snapshot) {
        if (snapshot.connectionState == ConnectionState.waiting) {
          return const Center(child: CircularProgressIndicator());
        }
        if (snapshot.hasError) {
          return Center(
            child: Padding(
              padding: const EdgeInsets.all(24),
              child: Column(
                mainAxisSize: MainAxisSize.min,
                children: [
                  const Icon(Icons.cloud_off, color: FleetColors.amber),
                  const SizedBox(height: 8),
                  Text(snapshot.error.toString(), textAlign: TextAlign.center),
                  TextButton.icon(
                    onPressed: () => setState(_load),
                    icon: const Icon(Icons.refresh),
                    label: const Text('Retry'),
                  ),
                ],
              ),
            ),
          );
        }

        final trips = (snapshot.data ?? const <FleetTrip>[])
            .where((trip) => !_hiddenLocalInspectionTripIds.contains(trip.id))
            .toList();
        return RefreshIndicator(
          onRefresh: _refresh,
          child: ListView(
            physics: const AlwaysScrollableScrollPhysics(),
            padding: const EdgeInsets.only(bottom: 20),
            children: [
              adminSection('Trucks in use now'),
              _trucksInUse(),
              adminSection('Trips linked to assignments'),
              if (trips.isEmpty)
                adminEmpty('No trip history available')
              else
                ...trips.map(_tripCard),
            ],
          ),
        );
      },
    ),
  );

  Widget _tripCard(FleetTrip trip) {
    final status = _statusLabel(trip.status);
    final statusColor = _statusColor(trip.status);
    final route = [trip.origin, trip.destination]
        .where((place) => place != null && place.trim().isNotEmpty)
        .join(' → ');

    return adminCard(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              CircleAvatar(
                backgroundColor: statusColor.withValues(alpha: 0.12),
                child: Icon(_statusIcon(trip.status), color: statusColor),
              ),
              const SizedBox(width: 12),
              Expanded(
                child: Text(
                  'Trip #${trip.id}',
                  style: const TextStyle(
                    fontWeight: FontWeight.w700,
                    color: FleetColors.navy,
                  ),
                ),
              ),
              Flexible(
                child: Container(
                  padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 5),
                  decoration: BoxDecoration(
                    color: statusColor.withValues(alpha: 0.12),
                    borderRadius: BorderRadius.circular(20),
                  ),
                  child: Text(
                    status,
                    textAlign: TextAlign.center,
                    style: TextStyle(
                      color: statusColor,
                      fontSize: 12,
                      fontWeight: FontWeight.w700,
                    ),
                  ),
                ),
              ),
            ],
          ),
          const SizedBox(height: 12),
          Text([
            'Driver: ${_joined([trip.driverName, trip.driverCode])}',
            'Vehicle: ${_joined([trip.registrationNumber, trip.vehicleCode])}',
            if (trip.assignmentId != null) 'Assignment: #${trip.assignmentId}',
            if (route.isNotEmpty) 'Route: $route',
            'Started: ${_formatDate(trip.startedAt)}',
            if (trip.endedAt != null) 'Ended: ${_formatDate(trip.endedAt)}',
          ].join('\n')),
        ],
      ),
    );
  }

  String _joined(List<String> values) {
    final nonEmpty = values.where((value) => value.trim().isNotEmpty).toList();
    return nonEmpty.isEmpty ? 'Unknown' : nonEmpty.join(' · ');
  }

  String _statusLabel(String raw) => switch (raw.toUpperCase()) {
    'ONGOING' => 'Ongoing',
    'COMPLETED' => 'Completed',
    'CANCELLED' => 'Cancelled',
    'AWAITING_START_EVIDENCE' => 'Awaiting start evidence',
    'AWAITING_END_EVIDENCE' => 'Awaiting end evidence',
    _ => raw.isEmpty ? 'Unknown' : raw.replaceAll('_', ' '),
  };

  Color _statusColor(String raw) => switch (raw.toUpperCase()) {
    'ONGOING' => FleetColors.green,
    'COMPLETED' => FleetColors.blue,
    'AWAITING_END_EVIDENCE' => FleetColors.amber,
    _ => FleetColors.muted,
  };

  IconData _statusIcon(String raw) => switch (raw.toUpperCase()) {
    'ONGOING' => Icons.local_shipping_outlined,
    'COMPLETED' => Icons.check_circle_outline,
    _ => Icons.history,
  };

  String _formatDate(String? raw) {
    if (raw == null || raw.isEmpty) return '—';
    final date = DateTime.tryParse(raw)?.toLocal();
    if (date == null) return raw;
    final day = date.day.toString().padLeft(2, '0');
    final month = date.month.toString().padLeft(2, '0');
    final hour = date.hour.toString().padLeft(2, '0');
    final minute = date.minute.toString().padLeft(2, '0');
    return '$day/$month/${date.year} $hour:$minute';
  }
}
