package com.dsports.identity.application.usecase;

import com.dsports.identity.application.port.RoleAdminRepository;
import com.dsports.shared.application.TransactionRunner;

import java.time.Clock;

/** Administrators giving and taking away the ground-owner role. A role removed here stays in the person's access token until it expires (up to 15 minutes). */
public class ManageGroundOwnersUseCase extends ManageRoleHoldersUseCase {

    /** The one role this use case manages. */
    public static final String ROLE = "GROUND_OWNER";

    public ManageGroundOwnersUseCase(RoleAdminRepository roles, TransactionRunner transactions, Clock clock) {
        super(ROLE, "a ground owner", roles, transactions, clock);
    }
}
