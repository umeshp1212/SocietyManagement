package com.society.module.cashbook.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CashBookCancelRequest {

    @NotBlank(message = "Cancellation reason is required")
    @Size(max = 500)
    private String reason;
}
