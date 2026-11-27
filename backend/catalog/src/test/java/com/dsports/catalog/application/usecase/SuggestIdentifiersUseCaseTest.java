package com.dsports.catalog.application.usecase;

import com.dsports.catalog.application.port.ProductRepository;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SuggestIdentifiersUseCaseTest {

    private final ProductRepository repository = mock(ProductRepository.class);
    private final SuggestIdentifiersUseCase useCase = new SuggestIdentifiersUseCase(repository);

    @Test
    void theSkuComesFromTheNameAndVariantWithoutSymbols() {
        assertThat(SuggestIdentifiersUseCase.skuBase("Kashmir Willow Bat!", "Size 5")).isEqualTo("KASHMIR-WILLOW-BAT-SIZE-5");
        assertThat(SuggestIdentifiersUseCase.skuBase("   ", null)).isEqualTo("PRODUCT");
    }

    @Test
    void aTakenSkuGetsTheNextFreeNumber() {
        when(repository.existsBySku(any())).thenReturn(Mono.just(true), Mono.just(true), Mono.just(false));
        StepVerifier.create(useCase.suggestSku("Bat", "A")).expectNext("BAT-A-3").verifyComplete();
    }

    @Test
    void aVeryLongNameStillFitsTheSkuLimit() {
        when(repository.existsBySku(any())).thenReturn(Mono.just(false));
        StepVerifier.create(useCase.suggestSku("x".repeat(120), null)).assertNext(sku -> assertThat(sku).hasSize(50)).verifyComplete();
    }

    @Test
    void theSlugIsTheNameInWebFormAndAvoidsTakenOnes() {
        when(repository.existsBySlug(any())).thenReturn(Mono.just(true), Mono.just(false));
        StepVerifier.create(useCase.suggestSlug("Willow Bat (Pro)")).expectNext("willow-bat-pro-2").verifyComplete();
    }
}
