package com.society.module.owner.dto;

import com.society.enums.BhkType;
import com.society.enums.OccupancyStatus;
import com.society.enums.ParkingType;
import com.society.enums.UnitType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UnitCreateRequest {

    @NotBlank(message = "Unit number is required")
    @Size(max = 20, message = "Unit number must not exceed 20 characters")
    private String unitNumber;

    @Size(max = 10, message = "Wing must not exceed 10 characters")
    private String wing;

    @Size(max = 10, message = "Floor must not exceed 10 characters")
    private String floor;

    @NotNull(message = "Unit type is required")
    private UnitType unitType;

    private BhkType bhkType;

    private BigDecimal areaSqft;

    @NotNull(message = "Monthly maintenance amount is required")
    private BigDecimal monthlyMaintenanceAmount;

    /**
     * Water charges specific to this unit (based on tank configuration)
     */
    private BigDecimal waterCharges;

    /**
     * Optional per-unit tank count override (blank = use BHK-type default from water config)
     */
    @jakarta.validation.constraints.Min(value = 0, message = "Water tank count cannot be negative")
    private Integer waterTankCount;

    /**
     * Parking type: NONE, TWO_WHEELER, FOUR_WHEELER, BOTH. Informational label; the actual
     * parking charge is driven by the slot counts below (rate x count per vehicle type).
     */
    private ParkingType parkingType;

    /**
     * Number of two-wheeler parking slots for this unit. Billed as (two-wheeler rate x count).
     */
    @jakarta.validation.constraints.Min(value = 0, message = "Two-wheeler count cannot be negative")
    private Integer twoWheelerCount;

    /**
     * Number of four-wheeler parking slots for this unit. Billed as (four-wheeler rate x count).
     */
    @jakarta.validation.constraints.Min(value = 0, message = "Four-wheeler count cannot be negative")
    private Integer fourWheelerCount;

    /**
     * When true, this unit cannot pay online. Null leaves the current value unchanged on update.
     */
    private Boolean onlinePaymentDisabled;

    /**
     * Occupancy status: SELF_OCCUPIED, RENTED, VACANT.
     * Optional on create (defaults to VACANT); settable on update.
     */
    private OccupancyStatus occupancyStatus;
}
