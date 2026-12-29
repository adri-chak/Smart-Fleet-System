package com.smartfleet.smartfleetbackend.Service;

import com.smartfleet.smartfleetbackend.Repository.DriverRepository;
import com.smartfleet.smartfleetbackend.Repository.DriverVehicleAssignmentRepository;
import com.smartfleet.smartfleetbackend.Repository.TripRepository;
import com.smartfleet.smartfleetbackend.Repository.VehicleQrCodeRepository;
import com.smartfleet.smartfleetbackend.Repository.VehicleRepository;
import com.smartfleet.smartfleetbackend.entity.Driver;
import com.smartfleet.smartfleetbackend.entity.DriverVehicleAssignment;
import com.smartfleet.smartfleetbackend.entity.Trip;
import com.smartfleet.smartfleetbackend.entity.Vehicle;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DriverVehicleAssignmentServiceTest {
    private final DriverVehicleAssignmentRepository assignments = mock(DriverVehicleAssignmentRepository.class);
    private final DriverRepository drivers = mock(DriverRepository.class);
    private final VehicleRepository vehicles = mock(VehicleRepository.class);
    private final TripRepository trips = mock(TripRepository.class);
    private final DriverVehicleAssignmentService service = new DriverVehicleAssignmentService(
            assignments, drivers, vehicles, mock(VehicleQrCodeRepository.class), trips);

    private final Driver rahul = driver(1L, "Rahul");
    private final Driver rohan = driver(2L, "Rohan");
    private final Vehicle truck1 = vehicle(1L, "TRUCK-1");
    private final Vehicle truck2 = vehicle(2L, "TRUCK-2");

    @BeforeEach
    void setUp() {
        when(drivers.findById(1L)).thenReturn(Optional.of(rahul));
        when(vehicles.findById(1L)).thenReturn(Optional.of(truck1));
        when(assignments.save(any())).thenAnswer(call -> call.getArgument(0));
        when(assignments.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));
    }

    @Test
    void scanningAnotherTruckReleasesTheUnusedOne() {
        DriverVehicleAssignment old = held(10L, rahul, truck2);

        DriverVehicleAssignment created = service.createAssignment(1L, 1L);

        assertEquals("RELEASED", old.getStatus());
        assertEquals("ACTIVE", created.getStatus());
        assertSame(truck1, created.getVehicle());
    }

    @Test
    void unfinishedTripKeepsTheDriverOnThatTruck() {
        DriverVehicleAssignment old = held(10L, rahul, truck2);
        withTrip(old, "ONGOING");

        assertRefused("TRUCK-2", () -> service.createAssignment(1L, 1L));
        assertEquals("ACTIVE", old.getStatus());
    }

    @Test
    void scanningTheSameTruckNextDayRenewsIt() {
        DriverVehicleAssignment old = held(10L, rahul, truck1);
        old.setAssignedDate(LocalDate.now().minusDays(1));

        assertSame(old, service.createAssignment(1L, 1L));
        assertEquals(LocalDate.now(), old.getAssignedDate());
        assertEquals("ACTIVE", old.getStatus());
    }

    @Test
    void scanWithoutATripDoesNotBlockAnotherDriver() {
        DriverVehicleAssignment old = held(10L, rohan, truck1);

        assertSame(rahul, service.createAssignment(1L, 1L).getDriver());
        assertEquals("RELEASED", old.getStatus());
    }

    @Test
    void truckIsListedAsTakenOnlyWhenItHasATrip() {
        DriverVehicleAssignment old = held(10L, rohan, truck1);
        when(assignments.findByStatusIgnoreCase("ACTIVE")).thenReturn(List.of(old));
        assertTrue(service.getActiveAssignments().isEmpty());

        withTrip(old, "ONGOING");
        assertEquals(73L, service.getActiveAssignments().get(0).tripId());
    }

    @Test
    void truckOnATripStaysTakenForDays() {
        DriverVehicleAssignment old = held(10L, rohan, truck1);
        old.setAssignedDate(LocalDate.now().minusDays(3));
        withTrip(old, "ONGOING");

        assertRefused("Rohan", () -> service.createAssignment(1L, 1L));
        assertEquals("ACTIVE", old.getStatus());
    }

    @Test
    void driverCancelsAPendingTripOnlyWhenAsked() {
        DriverVehicleAssignment held = held(10L, rahul, truck1);
        Trip trip = withTrip(held, "AWAITING_START_EVIDENCE");

        assertRefused("not finished", () -> service.releaseAssignment(10L, false));

        service.releaseAssignment(10L, true);
        assertEquals("CANCELLED", trip.getStatus());
        assertEquals("RELEASED", held.getStatus());
    }

    @Test
    void onlyForceReleaseCancelsARunningTrip() {
        DriverVehicleAssignment held = held(10L, rahul, truck1);
        Trip trip = withTrip(held, "ONGOING");

        assertRefused("Ask the admin", () -> service.releaseAssignment(10L, true));
        assertEquals("ONGOING", trip.getStatus());

        service.forceReleaseAssignment(10L);
        assertEquals("CANCELLED", trip.getStatus());
        assertEquals("RELEASED", held.getStatus());
    }

    private void assertRefused(String expectedText, Runnable action) {
        ResponseStatusException error = assertThrows(ResponseStatusException.class, action::run);
        assertEquals(409, error.getStatusCode().value());
        assertTrue(error.getReason().contains(expectedText), error.getReason());
    }

    private DriverVehicleAssignment held(Long id, Driver driver, Vehicle vehicle) {
        DriverVehicleAssignment assignment = new DriverVehicleAssignment();
        ReflectionTestUtils.setField(assignment, "assignmentId", id);
        assignment.setDriver(driver);
        assignment.setVehicle(vehicle);
        assignment.setAssignedDate(LocalDate.now());
        assignment.setStartTime(LocalDateTime.now());
        assignment.setStatus("ACTIVE");
        when(assignments.findByIdForUpdate(id)).thenReturn(Optional.of(assignment));
        when(assignments.findActiveByDriverForUpdate(driver.getDriverId())).thenReturn(Optional.of(assignment));
        when(assignments.findActiveByVehicleForUpdate(vehicle.getVehicleId())).thenReturn(Optional.of(assignment));
        return assignment;
    }

    private Trip withTrip(DriverVehicleAssignment assignment, String status) {
        Trip trip = new Trip();
        ReflectionTestUtils.setField(trip, "tripId", 73L);
        trip.setAssignment(assignment);
        trip.setStatus(status);
        when(trips.findByAssignment_AssignmentIdAndStatusIn(eq(assignment.getAssignmentId()), any()))
                .thenReturn(List.of(trip));
        return trip;
    }

    private static Driver driver(Long id, String name) {
        Driver driver = new Driver();
        ReflectionTestUtils.setField(driver, "driverId", id);
        driver.setFullName(name);
        driver.setStatus("ACTIVE");
        return driver;
    }

    private static Vehicle vehicle(Long id, String registration) {
        Vehicle vehicle = new Vehicle();
        ReflectionTestUtils.setField(vehicle, "vehicleId", id);
        vehicle.setRegistrationNumber(registration);
        vehicle.setStatus("ACTIVE");
        return vehicle;
    }
}
