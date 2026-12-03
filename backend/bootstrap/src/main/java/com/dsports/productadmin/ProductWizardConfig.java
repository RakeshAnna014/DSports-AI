package com.dsports.productadmin;

import com.dsports.catalog.application.usecase.AuditedProductAdmin;
import com.dsports.catalog.application.usecase.SuggestIdentifiersUseCase;
import com.dsports.inventory.application.usecase.CreateInventoryUseCase;
import com.dsports.pricing.application.usecase.ActivatePriceUseCase;
import com.dsports.pricing.application.usecase.CreatePriceUseCase;
import com.dsports.pricing.application.usecase.GetPricesUseCase;
import com.dsports.pricing.application.usecase.UpdatePriceUseCase;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.transaction.reactive.TransactionalOperator;

import java.util.UUID;

/** Wires the product wizard across the catalog, pricing and inventory modules (the only place that knows all three). */
@Configuration
public class ProductWizardConfig {

    @Bean
    public ProductWizardService productWizardService(AuditedProductAdmin products, SuggestIdentifiersUseCase identifiers,
                                                     CreatePriceUseCase createPrice, ActivatePriceUseCase activatePrice,
                                                     UpdatePriceUseCase updatePrice, GetPricesUseCase getPrices,
                                                     CreateInventoryUseCase createInventory, TransactionalOperator transactionalOperator,
                                                     @Value("${app.catalog.default-warehouse-id:00000000-0000-0000-0000-000000009001}") UUID defaultWarehouse,
                                                     @Value("${app.catalog.currency:INR}") String currency) {
        return new ProductWizardService(products, identifiers, createPrice, activatePrice, updatePrice, getPrices, createInventory, transactionalOperator, defaultWarehouse, currency);
    }

    @Bean
    public BulkProductService bulkProductService(DatabaseClient databaseClient, ProductWizardService wizard, TransactionalOperator transactionalOperator) {
        return new BulkProductService(databaseClient, wizard, transactionalOperator);
    }
}
