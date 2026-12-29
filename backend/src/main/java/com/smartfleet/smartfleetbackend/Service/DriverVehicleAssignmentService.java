package com.smartfleet.smartfleetbackend.Service;

import com.smartfleet.smartfleetbackend.Repository.DriverRepository;
import com.smartfleet.smartfleetbackend.Repository.DriverVehicleAssignmentRepository;
import com.smartfleet.smartfleetbackend.Repository.TripRepository;
import com.smartfleet.smartfleetbackend.Repository.VehicleRepository;
import com.smartfleet.smartfleetbackend.Repository.VehicleQrCodeRepository;
import com.smartfleet.smartfleetbackend.dto.ActiveAssignmentResponse;
import com.smartfleet.smartfleetbackend.entity.Driver;
import com.smartfleet.smartfleetbackend.entity.DriverVehicleAssignment;
import com.smartfleet.smartfleetbackend.entity.Trip;
import com.smartfleet.smartfleetbackend.entity.Vehicle;
import com.smartfleet.smartfleetbackend.entity.VehicleQrCode;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * A truck is taken only while there is a trip on it. A scan without a trip holds nothing:
 * the next scan of that truck, or of another truck by the same driver, replaces it.
 */
@Service
public class DriverVehicleAssignmentService {

    private static final List<String> UNFINISHED_TRIP_STATUSES =
            List.of("ONGOING", "AWAITING_START_EVIDENCE", "AWAITING_END_EVIDENCE");

    private final DriverVehicleAssignmentRepository assignmentRepository;
    private final DriverRepository driverRepository;
    private final VehicleRepository vehicleRepository;
    private final VehicleQrCodeRepository vehicleQrCodeRepository;
    private final TripRepository tripRepository;

    public DriverVehicleAssignmentService(
            DriverVehicleAssignmentRepository assignmentRepository,
            DriverRepository driverRepository,
            VehicleRepository vehicleRepository,
            VehicleQrCodeRepository vehicleQrCodeRepository,
            TripRepository tripRepository) {

        this.assignmentRepository = assignmentRepository;
        this.driverRepository = driverRepository;
        this.vehicleRepository = vehicleRepository;
        this.vehicleQrCodeRepository = vehicleQrCodeRepository;
        this.tripRepository = tripRepository;
    }

    @Transactional
    public DriverVehicleAssignment createAssignment(
            Long driverId,
            Long vehicleId) {

        Vehicle vehicle = vehicleRepository.findById(vehicleId)
                .orElseThrow(() -> error(HttpStatus.NOT_FOUND, "Vehicle not found."));

        return assign(findDriver(driverId), vehicle);
    }

    @Transactional
    public DriverVehicleAssignment createAssignmentByQr(
            Long driverId,
            Long selectedVehicleId,
            String qrIdentifier) {

        Driver driver = findDriver(driverId);

        VehicleQrCode qrCode = vehicleQrCodeRepository
                .findByQrIdentifier(qrIdentifier)
                .orElseThrow(() -> error(HttpStatus.NOT_FOUND,
                        "This QR code is not registered to any truck."));

        if (!"ACTIVE".equalsIgnoreCase(qrCode.getStatus())) {
            throw error(HttpStatus.CONFLICT, "This QR code has been turned off. Ask the admin for a new one.");
        }

        Vehicle vehicle = qrCode.getVehicle();

        if (vehicle == null) {
            throw error(HttpStatus.CONFLICT, "No truck is linked to this QR code.");
        }

        if (selectedVehicleId == null
                || !selectedVehicleId.equals(vehicle.getVehicleId())) {
            throw error(HttpStatus.CONFLICT,
                    "This QR belongs to " + vehicle.getRegistrationNumber()
                            + ", not the truck you selected.");
        }

        return assign(driver, vehicle);
    }

    /**
     * Gives the truck back. A trip still waiting for its start photo is cancelled only when
     * asked; a trip already on the road can only be cancelled by an admin or manager.
     */
    @Transactional
    public void releaseAssignment(Long assignmentId, boolean cancelPendingTrip) {
        release(assignmentId, cancelPendingTrip, false);
    }

    @Transactional
    public void forceReleaseAssignment(Long assignmentId) {
        release(assignmentId, true, true);
    }

    @Transactional(readOnly = true)
    public List<ActiveAssignmentResponse> getActiveAssignments() {
        return assignmentRepository.findByStatusIgnoreCase("ACTIVE").stream()
                .flatMap(assignment -> unfinishedTrips(assignment).stream().limit(1)
                        .map(trip -> new ActiveAssignmentResponse(
                                assignment.getAssignmentId(),
                                assignment.getVehicle().getVehicleId(),
                                assignment.getVehicle().getRegistrationNumber(),
                                assignment.getDriver().getDriverId(),
                                assignment.getDriver().getFullName(),
                                assignment.getStartTime(),
                                trip.getTripId(),
                                trip.getStatus())))
                .toList();
    }

    public List<DriverVehicleAssignment> getAllAssignments() {
        return assignmentRepository.findAll();
    }

    public List<DriverVehicleAssignment> getDriverAssignments(
            Long driverId) {

        return assignmentRepository
                .findByDriver_DriverId(driverId);
    }

    private DriverVehicleAssignment assign(Driver driver, Vehicle vehicle) {
        validateDriverAndVehicle(driver, vehicle);

        DriverVehicleAssignment own = assignmentRepository
                .findActiveByDriverForUpdate(driver.getDriverId())
                .orElse(null);

        if (own != null) {
            Trip trip = unfinishedTrip(own);
            if (trip != null) {
                throw error(HttpStatus.CONFLICT,
                        "You still have unfinished trip #" + trip.getTripId() + " on "
                                + own.getVehicle().getRegistrationNumber()
                                + ". Finish or cancel it first.");
            }
            if (own.getVehicle().getVehicleId().equals(vehicle.getVehicleId())) {
                // Scanned again before starting: renew it, or yesterday's scan would be refused.
                own.setAssignedDate(LocalDate.now());
                own.setStartTime(LocalDateTime.now());
                return assignmentRepository.save(own);
            }
            close(own);
        }

        DriverVehicleAssignment other = assignmentRepository
                .findActiveByVehicleForUpdate(vehicle.getVehicleId())
                .orElse(null);

        if (other != null) {
            Trip trip = unfinishedTrip(other);
            if (trip != null) {
                throw error(HttpStatus.CONFLICT,
                        vehicle.getRegistrationNumber() + " is on trip #" + trip.getTripId()
                                + " with " + other.getDriver().getFullName() + ".");
            }
            close(other);
        }

        DriverVehicleAssignment assignment = new DriverVehicleAssignment();
        assignment.setDriver(driver);
        assignment.setVehicle(vehicle);
        assignment.setAssignedDate(LocalDate.now());
        assignment.setStartTime(LocalDateTime.now());
        assignment.setEndTime(null);
        assignment.setStatus("ACTIVE");
        assignment.setAssignmentSource("QR_SCAN");

        try {
            return assignmentRepository.saveAndFlush(assignment);
        } catch (DataIntegrityViolationException exception) {
            // Two scans at the same moment: the database lets only one of them win.
            throw error(HttpStatus.CONFLICT, "This truck was just taken by another driver. Please try again.");
        }
    }

    private void release(Long assignmentId, boolean cancelPendingTrip, boolean cancelAnyTrip) {
        DriverVehicleAssignment assignment = assignmentRepository.findByIdForUpdate(assignmentId)
                .orElseThrow(() -> error(HttpStatus.NOT_FOUND, "Assignment not found."));

        if (!"ACTIVE".equalsIgnoreCase(assignment.getStatus())) {
            return;
        }

        List<Trip> trips = unfinishedTrips(assignment);
        for (Trip trip : trips) {
            boolean pending = "AWAITING_START_EVIDENCE".equalsIgnoreCase(trip.getStatus());
            if (!cancelAnyTrip && !(pending && cancelPendingTrip)) {
                throw error(HttpStatus.CONFLICT,
                        "Trip #" + trip.getTripId() + " is not finished, so the truck cannot be released."
                                + (pending ? "" : " Ask the admin if you cannot complete it."));
            }
        }
        for (Trip trip : trips) {
            trip.setStatus("CANCELLED");
            if (trip.getEndTime() == null) {
                trip.setEndTime(LocalDateTime.now());
            }
            tripRepository.save(trip);
        }
        close(assignment);
    }

    private void close(DriverVehicleAssignment assignment) {
        assignment.setStatus("RELEASED");
        assignment.setEndTime(LocalDateTime.now());
        // Written at once: the database allows one ACTIVE row per driver and per truck.
        assignmentRepository.saveAndFlush(assignment);
    }

    private List<Trip> unfinishedTrips(DriverVehicleAssignment assignment) {
        return tripRepository.findByAssignment_AssignmentIdAndStatusIn(
                assignment.getAssignmentId(), UNFINISHED_TRIP_STATUSES);
    }

    private Trip unfinishedTrip(DriverVehicleAssignment assignment) {
        return unfinishedTrips(assignment).stream().findFirst().orElse(null);
    }

    private Driver findDriver(Long driverId) {
        return driverRepository.findById(driverId)
                .orElseThrow(() -> error(HttpStatus.NOT_FOUND, "Driver not found."));
    }

    private void validateDriverAndVehicle(
            Driver driver,
            Vehicle vehicle) {

        if (!"ACTIVE".equalsIgnoreCase(driver.getStatus())) {
            throw error(HttpStatus.CONFLICT, "Your driver profile is not active. Contact the admin.");
        }

        if (!"ACTIVE".equalsIgnoreCase(vehicle.getStatus())) {
            throw error(HttpStatus.CONFLICT, vehicle.getRegistrationNumber() + " is not active.");
        }
    }

    private ResponseStatusException error(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }
}
