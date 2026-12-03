package com.dsports.identity.infrastructure.config;

import com.dsports.identity.application.port.EventPublisher;
import com.dsports.identity.application.port.NotificationGateway;
import com.dsports.identity.application.port.OAuthProviderGateway;
import com.dsports.identity.application.port.PasswordEncoder;
import com.dsports.identity.application.port.RefreshTokenRepository;
import com.dsports.identity.application.port.RefreshTokenHasher;
import com.dsports.identity.application.port.ShopperProfileRepository;
import com.dsports.identity.application.port.SportTaxonomyPort;
import com.dsports.identity.application.port.TokenProvider;
import com.dsports.identity.application.usecase.ShopperProfileUseCase;
import com.dsports.identity.infrastructure.persistence.repository.ShopperProfileR2dbcAdapter;
import com.dsports.identity.application.port.UserRepository;
import com.dsports.identity.application.usecase.CreateAddressUseCase;
import com.dsports.identity.application.usecase.DeleteAddressUseCase;
import com.dsports.identity.application.usecase.GetAddressesUseCase;
import com.dsports.identity.application.usecase.GetCustomerProfileUseCase;
import com.dsports.identity.application.usecase.LoginUseCase;
import com.dsports.identity.application.usecase.LogoutUseCase;
import com.dsports.identity.application.usecase.RefreshTokenUseCase;
import com.dsports.identity.application.usecase.RegisterUserUseCase;
import com.dsports.identity.application.usecase.SetDefaultAddressUseCase;
import com.dsports.identity.application.usecase.UpdateAddressUseCase;
import com.dsports.identity.application.usecase.UpdateCustomerProfileUseCase;
import com.dsports.identity.domain.model.UserProfileManagementService;
import com.dsports.identity.infrastructure.event.SpringEventPublisherAdapter;
import com.dsports.identity.infrastructure.notification.NotificationGatewayStub;
import com.dsports.identity.infrastructure.oauth.OAuthProviderGatewayStub;
import com.dsports.identity.infrastructure.persistence.mapper.CustomerEntityMapper;
import com.dsports.identity.infrastructure.persistence.repository.RefreshTokenR2dbcRepositoryAdapter;
import com.dsports.identity.infrastructure.persistence.repository.SpringR2dbcAddressRepository;
import com.dsports.identity.infrastructure.persistence.repository.SpringR2dbcUserRepository;
import com.dsports.identity.infrastructure.persistence.repository.UserR2dbcRepositoryAdapter;
import com.dsports.identity.infrastructure.security.BCryptPasswordEncoderAdapter;
import com.dsports.identity.infrastructure.security.JwtTokenProvider;
import com.dsports.identity.infrastructure.security.Sha256RefreshTokenHasher;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.r2dbc.core.DatabaseClient;

import java.time.Duration;

@Configuration
public class IdentityInfrastructureConfiguration {

    @Bean
    public CustomerEntityMapper customerEntityMapper() {
        return new CustomerEntityMapper();
    }

    @Bean
    public UserRepository userRepository(
            DatabaseClient databaseClient,
            CustomerEntityMapper mapper,
            SpringR2dbcUserRepository springR2dbcUserRepository,
            SpringR2dbcAddressRepository springR2dbcAddressRepository,
            EventPublisher eventPublisher) {
        return new UserR2dbcRepositoryAdapter(databaseClient, mapper,
                springR2dbcUserRepository, springR2dbcAddressRepository, eventPublisher);
    }

    @Bean
    public com.dsports.identity.application.port.RoleAdminRepository roleAdminRepository(DatabaseClient databaseClient) {
        return new com.dsports.identity.infrastructure.persistence.repository.RoleAdminR2dbcRepositoryAdapter(databaseClient);
    }

    @Bean
    public com.dsports.identity.application.usecase.ManageGroundOwnersUseCase manageGroundOwnersUseCase(
            com.dsports.identity.application.port.RoleAdminRepository roleAdminRepository,
            com.dsports.shared.application.TransactionRunner transactionRunner, java.time.Clock clock) {
        return new com.dsports.identity.application.usecase.ManageGroundOwnersUseCase(roleAdminRepository, transactionRunner, clock);
    }

    @Bean
    public com.dsports.identity.application.usecase.ManageCatalogManagersUseCase manageCatalogManagersUseCase(
            com.dsports.identity.application.port.RoleAdminRepository roleAdminRepository,
            com.dsports.shared.application.TransactionRunner transactionRunner, java.time.Clock clock) {
        return new com.dsports.identity.application.usecase.ManageCatalogManagersUseCase(roleAdminRepository, transactionRunner, clock);
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoderAdapter();
    }

    @Bean
    public EventPublisher eventPublisher(ApplicationEventPublisher applicationEventPublisher) {
        return new SpringEventPublisherAdapter(applicationEventPublisher);
    }

    @Bean
    public NotificationGateway notificationGateway() {
        return new NotificationGatewayStub();
    }

    @Bean
    public OAuthProviderGateway oAuthProviderGateway() {
        return new OAuthProviderGatewayStub();
    }

    @Bean
    public JwtTokenProvider jwtTokenProvider(
            @Value("${app.jwt.secret:}") String secret,
            @Value("${app.jwt.access-token-expiration:15m}") Duration accessTokenExpiration,
            @Value("${app.jwt.refresh-token-expiration:7d}") Duration refreshTokenExpiration,
            @Value("${app.jwt.issuer:dsports}") String issuer,
            @Value("${app.jwt.audience:dsports-api}") String audience,
            @Value("${app.jwt.algorithm:HS256}") String algorithm,
            @Value("${app.jwt.private-key-pem:}") String privateKeyPem) {
        if ("RS256".equalsIgnoreCase(algorithm)) {
            return JwtTokenProvider.rsa(com.dsports.identity.infrastructure.security.RsaKeys.privateKeyFromPem(privateKeyPem), accessTokenExpiration, refreshTokenExpiration, issuer, audience);
        }
        if (!"HS256".equalsIgnoreCase(algorithm)) {
            throw new IllegalStateException("app.jwt.algorithm must be HS256 (shared secret, the default) or RS256 (private key; the public key is published at /.well-known/jwks.json)");
        }
        return new JwtTokenProvider(secret, accessTokenExpiration, refreshTokenExpiration, issuer, audience);
    }

    @Bean
    public RefreshTokenHasher refreshTokenHasher() {
        return new Sha256RefreshTokenHasher();
    }

    @Bean
    public RefreshTokenRepository refreshTokenRepository(DatabaseClient databaseClient) {
        return new RefreshTokenR2dbcRepositoryAdapter(databaseClient);
    }

    @Bean
    public LoginUseCase loginUseCase(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            TokenProvider tokenProvider,
            RefreshTokenRepository refreshTokenRepository,
            RefreshTokenHasher refreshTokenHasher) {
        return new LoginUseCase(userRepository, passwordEncoder, tokenProvider, refreshTokenRepository, refreshTokenHasher);
    }

    @Bean
    public RefreshTokenUseCase refreshTokenUseCase(
            RefreshTokenRepository refreshTokenRepository,
            UserRepository userRepository,
            TokenProvider tokenProvider,
            RefreshTokenHasher refreshTokenHasher) {
        return new RefreshTokenUseCase(refreshTokenRepository, userRepository, tokenProvider, refreshTokenHasher);
    }

    @Bean
    public LogoutUseCase logoutUseCase(RefreshTokenRepository refreshTokenRepository, RefreshTokenHasher refreshTokenHasher) {
        return new LogoutUseCase(refreshTokenRepository, refreshTokenHasher);
    }

    @Bean
    public RegisterUserUseCase registerUserUseCase(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            EventPublisher eventPublisher) {
        return new RegisterUserUseCase(userRepository, passwordEncoder, eventPublisher);
    }

    @Bean
    public UserProfileManagementService userProfileManagementService() {
        return new UserProfileManagementService();
    }

    @Bean
    public GetCustomerProfileUseCase getCustomerProfileUseCase(UserRepository userRepository) {
        return new GetCustomerProfileUseCase(userRepository);
    }

    @Bean
    public UpdateCustomerProfileUseCase updateCustomerProfileUseCase(
            UserRepository userRepository,
            UserProfileManagementService profileService) {
        return new UpdateCustomerProfileUseCase(userRepository, profileService);
    }

    @Bean
    public GetAddressesUseCase getAddressesUseCase(UserRepository userRepository) {
        return new GetAddressesUseCase(userRepository);
    }

    @Bean
    public CreateAddressUseCase createAddressUseCase(UserRepository userRepository) {
        return new CreateAddressUseCase(userRepository);
    }

    @Bean
    public UpdateAddressUseCase updateAddressUseCase(UserRepository userRepository) {
        return new UpdateAddressUseCase(userRepository);
    }

    @Bean
    public DeleteAddressUseCase deleteAddressUseCase(UserRepository userRepository) {
        return new DeleteAddressUseCase(userRepository);
    }

    @Bean
    public SetDefaultAddressUseCase setDefaultAddressUseCase(UserRepository userRepository) {
        return new SetDefaultAddressUseCase(userRepository);
    }

    @Bean
    public ShopperProfileRepository shopperProfileRepository(DatabaseClient databaseClient) {
        return new ShopperProfileR2dbcAdapter(databaseClient);
    }

    @Bean
    public ShopperProfileUseCase shopperProfileUseCase(ShopperProfileRepository repository, SportTaxonomyPort taxonomy, java.time.Clock clock) {
        return new ShopperProfileUseCase(repository, taxonomy, clock);
    }
}
