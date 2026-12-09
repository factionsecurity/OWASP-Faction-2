package com.faction.clientportal.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * The exception fields of a vulnerability as they were before an app owner's risk-acceptance
 * request, so a withdrawn or rejected request can put them back.
 *
 * <p>Stored in a JSON column: plain fields only. A derived {@code is*()}/{@code get*()} helper would
 * be serialized into the jsonb by Jackson.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ExceptionSnapshot {
    private String exceptionNumber;
    private LocalDateTime exceptionStartDate;
    private String exceptionApproval;
    private String exceptionState;
    private LocalDateTime exceptionExpiryDate;
    private String exceptionJustification;
    private Boolean exceptionNoExpiry;
}
