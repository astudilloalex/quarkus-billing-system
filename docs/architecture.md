# Architecture and HTTP conventions

The Gradle project is one deployable JVM application. Organize real capabilities
under `com.astudillo.billing.<capability>` as they appear:

- `domain`: Java-standard-library business types and invariants, independent
  of frameworks, transport, serialization and persistence.
- `application`: use cases, orchestration, outgoing port interfaces and
  explicit application errors. Mutiny `Uni` may express asynchronous
  application boundaries.
- `adapter.http`, `adapter.persistence`, and other adapters: Quarkus REST
  resources, DTOs, Panache entities/repositories, OIDC, XML, SOAP, signing and
  file/PDF infrastructure. Translate transport/entity objects at boundaries.

Dependency direction: incoming adapter → application → domain; outgoing adapter
implements an application-owned port and depends inward. Domain must never
import Quarkus, Jakarta REST, Jackson, persistence, Vert.x or Mutiny. CDI wires
implementations; no second container or generic universal repository.

For example, an invoice resource will translate an English request DTO into the
issuance use case's input. That use case will validate domain values and
coordinate persistence and a scheduled job via ports. The PostgreSQL adapter
persists the snapshot; a worker will use the XML, signing and SOAP adapters
outside the HTTP transaction, and execute blocking I/O, signing and PDF work
on a worker rather than an event loop. The resource returns a view of the
accepted document, not a persistence entity.

## HTTP conventions

- Business base path: `/api/v1`; plural English nouns, kebab-case route segments,
  camelCase JSON, UUID strings, and ISO 8601 UTC instants (ending in `Z`).
- SRI XML and SOAP names, fiscal codes and original response messages remain
  official spellings.
- Use `application/problem+json` (RFC 9457) with `type`, `title`, `status`,
  `detail`, `instance` and stable `code`. Use `about:blank` until a problem
  type URI is documented. Validation failures also include `errors` with
  `field` and `message` for each reported field. Do not echo request bodies,
  query strings, stack traces or persistence errors.
- Parse syntax at the adapter (e.g. `HttpInputs.uuid` and `integer`) and
  validate business values in the domain/application. HTTP 400 means malformed
  syntax; 422 means well-formed input violates a constraint. 401 requires
  authentication and retains the Bearer challenge; 403 is insufficient
  permission, 404 missing scoped resource, 409 state/uniqueness conflict,
  500 generic unexpected failure. Return safe explicit application failures
  from use cases; never put infrastructure exception messages in them.
- OpenAPI at `/q/openapi` defines reusable Problem / FieldError schemas and a
  422 response example. Each business resource should reference these schemas.

The [reference HTTP filter](https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/common/filters/http-exception.filter.ts)
returns `{success:false,error:...}` and may include a development stack trace.
This migration deliberately replaces it with English RFC 9457 failures and a
versioned base path, while keeping SRI messages as fiscal response data.
The [reference composition](https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/app.module.ts)
uses Nest modules; this JVM application uses Quarkus CDI and inward dependency
boundaries.
