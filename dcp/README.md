# DCP Module - Decentralized Claims Protocol

This module implements the Eclipse Decentralized Claims Protocol (DCP) for managing Verifiable Credentials in dataspaces.

## 📚 Documentation

- **[Verifiable Credentials Guide](doc/VERIFIABLE_CREDENTIALS_GUIDE.md)** - Comprehensive guide for understanding and using Verifiable Credentials (start here if you're new to VCs)
- **[ProfileId Guide](doc/PROFILEID_GUIDE.md)** - Understanding the mandatory profileId field and how it's automatically determined
- **[Quick Start Guide](doc/quick_start.md)** - Fast-track testing with Postman examples
- **[Credential Examples](doc/credential_message_examples.md)** - Ready-to-use JSON examples
- **[DID document resolution and serving](doc/did-document-resolution.md)** - `did:web` URL mapping, participant-context selection and Spring endpoint registration
- **[Participant signing-key operations](doc/participant-key-management.md)** - configure, provision, rotate, and back up connector tenant and standalone Issuer keys
- **[Credential delivery authorization decision](doc/decisions/D-TEC-015-credential-delivery-token-forwarding.md)** - DCP v1.0.1 token flow, implementation choices, and sequence diagram
- **[DID participant signing keys](doc/did-document-resolution.md#participant-signing-keys)** - per-tenant keys in connector path mode and the single configured Issuer identity
- **[Fixed-mode root DID compatibility decision](doc/decisions/D-TEC-017-fixed-mode-root-did-compatibility.md)** - root alias for fixed path DIDs; path-mode root remains 404

## Modules

| Module | Purpose |
|---|---|
| `dcp-common` | Shared models, services and the participant context SPI (`it.eng.dcp.common.participant`) |
| `dcp-holder` | Credential Service: stores credentials and creates presentations |
| `dcp-verifier` | Verifier: requests and validates presentations |
| `dcp-issuer` | Issuer Service: credential issuance, status lists and key management |
| [`dcp-spi-testkit`](dcp-spi-testkit/README.md) | Abstract JUnit 5 contract tests for the participant context SPI; a host subclasses them to prove its implementation isolates participants |
| `dcp-e2e-tests` | End-to-end tests of the Holder, Verifier and Issuer flows |

## Overview

This module provides an auto-configuration for the DCP feature set so it will register its beans when the `dcp` JAR is present on the application's classpath.

## Features

The DCP module provides two main services:

### 1. Credential Service (`/dcp/*`)
Acts as a secure vault for Verifiable Credentials:
- Receives and stores credentials issued by trusted authorities
- Creates Verifiable Presentations on demand for verifiers
- Manages credential lifecycle and revocation checks

### 2. Issuer Service (`/issuer/*`)
Enables credential issuance capabilities:
- Processes credential requests from holders
- Issues credentials with cryptographic proofs
- Tracks issuance status and manages approval workflows

## Auto-configuration

### What the auto-configuration does

- Registers `it.eng.dcp.holder.autoconfigure.DcpHolderAutoConfiguration` via Spring Boot's auto-configuration discovery (file: `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`).
- Binds the configuration properties under the `dcp.*` prefix to `it.eng.dcp.common.config.DcpProperties` (enabled via `@EnableConfigurationProperties` in the auto-config).
- Imports `DCPMongoConfig` to enable the module's Mongo repositories and related configuration.
- Component-scans only the `it.eng.dcp` package to register controllers, services and other beans belonging to this module.

### Important implementation notes

- `DcpProperties` must NOT be annotated with `@Component` or other stereotype annotations. It should be a plain `@ConfigurationProperties` class. The auto-configuration enables the properties binding, which creates the single properties bean. If `DcpProperties` is also annotated with `@Component`, you'll end up with two beans and ambiguous injection errors.

### Configuration control

- The holder auto-configuration is conditional on `dcp.holder.enabled` (default: `true`).
- The verifier auto-configuration is conditional on `dcp.verifier.enabled` (default: `true`).
  - To disable the holder module:

    ```properties
    dcp.holder.enabled=false
    ```

  - To disable the verifier module:

    ```properties
    dcp.verifier.enabled=false
    ```

  - By default both modules are enabled.

### Example usage

- To enable the modules (default): nothing to do if the `dcp-holder` / `dcp-verifier` JAR is on the classpath.
- To disable a module, add to `application.properties` (main app):

    ```properties
    dcp.holder.enabled=false
    # or
    dcp.verifier.enabled=false
    ```

### Testing and verification

- Start the application with the `dcp` module on the classpath and confirm that beans like `it.eng.dcp.service.SelfIssuedIdTokenService` are present.
- If you want an automated check, you can add a small Spring Boot test in the `dcp` module that uses `ApplicationContext` to assert the presence or absence of key beans depending on `dcp.enabled`.

### Notes for the main application

- Since you removed package scans in `ApplicationConnector.java`, the DCP module will rely on its auto-configuration to register its beans. Ensure the `dcp` module is included as a dependency (it already is in the parent/connector POM). Also ensure the `META-INF/spring/...AutoConfiguration.imports` resource is packaged into the JAR (Maven does this by default when placed under `src/main/resources`).

