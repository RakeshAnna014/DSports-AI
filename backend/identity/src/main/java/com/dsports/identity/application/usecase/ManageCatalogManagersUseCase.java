package com.dsports.identity.application.usecase;

import com.dsports.identity.application.port.RoleAdminRepository;
import com.dsports.shared.application.TransactionRunner;

import java.time.Clock;

/**
 * Administrators giving and taking away the catalog-manager role: staff who manage products (and nothing else: not payments, users or roles). The grant is audited like every role
 * change. A role removed here stays in the person's access token until it expires (up to 15 minutes), so the product routes also stop only then.
 */
public class ManageCatalogManagersUseCase extends ManageRoleHoldersUseCase {

    /** The one role this use case manages. */
    public static final String ROLE = "CATALOG_MANAGER";

    public ManageCatalogManagersUseCase(RoleAdminRepository roles, TransactionRunner transactions, Clock clock) {
        super(ROLE, "a catalog manager", roles, transactions, clock);
    }
}
