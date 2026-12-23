package wasichai.core.autoconfigure

import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.context.annotation.Bean
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.security.crypto.password.PasswordEncoder
import wasichai.core.admin.AdminService
import wasichai.core.admin.DeclaredRoles
import wasichai.core.admin.OrgUnitController
import wasichai.core.admin.OrgUnitService
import wasichai.core.admin.RoleAdminController
import wasichai.core.admin.ServiceAccountController
import wasichai.core.admin.ServiceAccountService
import wasichai.core.admin.UserAdminController
import wasichai.core.admin.UserOrgUnitsController
import wasichai.core.identity.AdminAudit
import wasichai.core.identity.CurrentUser
import wasichai.core.identity.LoginThrottle
import wasichai.core.identity.OrgUnitDirectory
import wasichai.core.identity.OwnPasswordController
import wasichai.core.identity.OwnPasswordService
import wasichai.core.identity.PasswordPolicy
import wasichai.core.identity.TokenRevocation
import wasichai.core.metadata.CustomFieldRepository
import wasichai.core.metadata.CustomObjectRepository
import wasichai.core.metadata.DeclaredModelRoles
import wasichai.core.metadata.DeclaredModels
import wasichai.core.metadata.MetadataChanges
import wasichai.core.metadata.MetadataService
import wasichai.core.metadata.ObjectActionRepository
import wasichai.core.metadata.ObjectSchemaManager
import wasichai.core.organization.OrganizationController
import wasichai.core.organization.OrganizationRepository
import wasichai.core.organization.OrganizationService
import wasichai.core.platform.ClusterLock
import wasichai.core.platform.WasichaiIdentityProperties
import wasichai.core.platform.WasichaiSchemas

// users, service accounts, roles, permissions, organizational units and the tenant itself
@AutoConfiguration(after = [WasichaiDataAutoConfiguration::class])
class WasichaiAdminAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    fun adminService(
        db: DatabaseClient,
        metadata: MetadataService,
        actions: ObjectActionRepository,
        passwordEncoder: PasswordEncoder,
        currentUser: CurrentUser,
        schemas: WasichaiSchemas,
        audit: AdminAudit,
        passwordPolicy: PasswordPolicy,
        revocation: TokenRevocation,
        identity: WasichaiIdentityProperties
    ): AdminService = AdminService(db, metadata, actions, passwordEncoder, currentUser, schemas, audit, passwordPolicy, revocation, identity.isOidc)

    // here, not with the other auth beans: it writes to the admin trail
    @Bean
    @ConditionalOnMissingBean
    fun ownPasswordService(
        db: DatabaseClient,
        schemas: WasichaiSchemas,
        passwordEncoder: PasswordEncoder,
        passwordPolicy: PasswordPolicy,
        revocation: TokenRevocation,
        audit: AdminAudit
    ): OwnPasswordService = OwnPasswordService(db, schemas, passwordEncoder, passwordPolicy, revocation, audit)

    @Bean
    @ConditionalOnMissingBean
    fun ownPasswordController(
        passwords: OwnPasswordService,
        throttle: LoginThrottle,
        currentUser: CurrentUser,
        identity: WasichaiIdentityProperties
    ): OwnPasswordController = OwnPasswordController(passwords, throttle, currentUser, identity.isOidc)

    // how DeclaredModels reaches the role methods above: metadata may not call admin (ADR-085)
    @Bean
    @ConditionalOnMissingBean
    fun declaredModelRoles(
        admin: AdminService,
        objects: CustomObjectRepository,
        fields: CustomFieldRepository,
        actions: ObjectActionRepository
    ): DeclaredModelRoles = DeclaredRoles(admin, objects, fields, actions)

    @Bean
    @ConditionalOnMissingBean
    fun userAdminController(admin: AdminService): UserAdminController = UserAdminController(admin)

    @Bean
    @ConditionalOnMissingBean
    fun roleAdminController(admin: AdminService): RoleAdminController = RoleAdminController(admin)

    @Bean
    @ConditionalOnMissingBean
    fun organizationRepository(
        db: DatabaseClient,
        schemas: WasichaiSchemas
    ): OrganizationRepository = OrganizationRepository(db, schemas)

    @Bean
    @ConditionalOnMissingBean
    fun organizationService(
        organizations: OrganizationRepository,
        objects: CustomObjectRepository,
        schema: ObjectSchemaManager,
        passwordEncoder: PasswordEncoder,
        currentUser: CurrentUser,
        db: DatabaseClient,
        schemas: WasichaiSchemas,
        audit: AdminAudit,
        passwordPolicy: PasswordPolicy,
        changes: MetadataChanges,
        declaredModels: DeclaredModels,
        identity: WasichaiIdentityProperties
    ): OrganizationService =
        OrganizationService(
            organizations,
            objects,
            schema,
            passwordEncoder,
            currentUser,
            db,
            schemas,
            audit,
            passwordPolicy,
            changes,
            declaredModels,
            identity.isOidc
        )

    @Bean
    @ConditionalOnMissingBean
    fun organizationController(organizations: OrganizationService): OrganizationController = OrganizationController(organizations)

    @Bean
    @ConditionalOnMissingBean
    fun serviceAccountService(
        db: DatabaseClient,
        passwordEncoder: PasswordEncoder,
        currentUser: CurrentUser,
        schemas: WasichaiSchemas,
        audit: AdminAudit,
        revocation: TokenRevocation,
        identity: WasichaiIdentityProperties
    ): ServiceAccountService = ServiceAccountService(db, passwordEncoder, currentUser, schemas, audit, revocation, identity.oidc.serviceAccountsByClientId.keys)

    @Bean
    @ConditionalOnMissingBean
    fun serviceAccountController(accounts: ServiceAccountService): ServiceAccountController = ServiceAccountController(accounts)

    @Bean
    @ConditionalOnMissingBean
    fun orgUnitService(
        db: DatabaseClient,
        currentUser: CurrentUser,
        schemas: WasichaiSchemas,
        clusterLock: ClusterLock,
        directory: OrgUnitDirectory,
        admin: AdminService,
        audit: AdminAudit
    ): OrgUnitService = OrgUnitService(db, currentUser, schemas, clusterLock, directory, admin, audit)

    @Bean
    @ConditionalOnMissingBean
    fun orgUnitController(units: OrgUnitService): OrgUnitController = OrgUnitController(units)

    @Bean
    @ConditionalOnMissingBean
    fun userOrgUnitsController(units: OrgUnitService): UserOrgUnitsController = UserOrgUnitsController(units)
}
