# FileZire — Plano de implementação da Fase 1 (Base)

Spec: `docs/superpowers/specs/2026-12-08-filezire-design.md`
Data: 2026-12-08

## Objetivo da fase

Ao final da Fase 1 deve ser possível: subir o servidor, logar no cliente Windows, navegar Categoria → Produto → Versões, criar uma versão com arquivos grandes (upload em partes retomável, checagem de duplicidade com ressalva, release notes estruturado), publicar e baixar arquivos com verificação de integridade.

Fora desta fase (Fases 2 e 3): WebSocket/notificações/bandeja, telas de Admin, auditoria visível, histórico de release notes, busca, descontinuação via UI, limpeza agendada, empacotamento MSI/Docker.

## Convenções

- Código e identificadores em inglês; textos de UI e mensagens de erro em português.
- TDD: cada tarefa começa pelo teste que falha, depois implementação mínima, depois `./gradlew <modulo>:test` verde, depois commit.
- Commits pequenos, um por tarefa, mensagem em inglês no imperativo, com `Co-Authored-By` quando gerado por Claude.
- Testes de integração do servidor usam **PostgreSQL embutido** (`io.zonky.test:embedded-postgres`) — sem Docker.
- Comandos assumem diretório `FileZire/` e Windows (`.\gradlew.bat`).

## Stack e versões (fixar no version catalog; conferir a última estável compatível no primeiro build)

| Item | Versão-alvo |
|---|---|
| Kotlin | 2.2.21 |
| JDK toolchain | 17 |
| Ktor (server + client) | 3.3.x |
| Exposed | 0.61.x (core, jdbc, java-time) |
| Flyway | 11.x (+ flyway-database-postgresql) |
| PostgreSQL JDBC | 42.7.x |
| HikariCP | 6.x |
| jBCrypt (`org.mindrot:jbcrypt`) | 0.4 |
| Compose Multiplatform | 1.9.x |
| kotlinx.serialization | 1.9.x |
| kotlinx.coroutines | 1.10.x |
| embedded-postgres (zonky) | 2.1.x |
| JNA (Credential Manager) | 5.17.x (`jna-platform`) |

## Estrutura alvo

```
FileZire/
  settings.gradle.kts            include(":shared", ":server", ":client")
  build.gradle.kts               (raiz: só plugins apply false)
  gradle/libs.versions.toml
  shared/src/main/kotlin/br/jss/filezire/shared/
      dto/ (AuthDtos.kt, CatalogDtos.kt, VersionDtos.kt, UploadDtos.kt, ErrorDto.kt)
      Role.kt, VersionStatus.kt, ErrorCode.kt, SemVerComparator.kt
  server/src/main/kotlin/br/jss/filezire/server/
      Application.kt, Config.kt
      db/ (Database.kt, Tables.kt)            resources/db/migration/V1__init.sql
      auth/ (PasswordHasher.kt, TokenService.kt, AuthService.kt, AuthRoutes.kt, Rbac.kt)
      catalog/ (CatalogService.kt, CatalogRoutes.kt)
      version/ (DuplicateChecker.kt, VersionService.kt, ReleaseNotesValidator.kt, VersionRoutes.kt)
      storage/ (BlobStorage.kt, FileSystemBlobStorage.kt)
      upload/ (UploadService.kt, UploadRoutes.kt)
      download/ (DownloadRoutes.kt)
      audit/ (AuditLogger.kt)
      error/ (ApiException.kt, StatusPages.kt)
  server/src/test/kotlin/...   (TestDb.kt, testApp helper, testes por pacote)
  client/src/main/kotlin/br/jss/filezire/client/
      Main.kt
      api/ (ApiClient.kt, TokenStore.kt, WindowsCredentialStore.kt)
      transfer/ (FileHasher.kt, UploadEngine.kt, DownloadEngine.kt, TransferQueueStore.kt)
      viewmodel/ (LoginViewModel.kt, BrowseViewModel.kt, VersionDetailViewModel.kt, UploadWizardViewModel.kt, TransfersViewModel.kt)
      ui/ (screens/..., components/...)
  client/src/test/kotlin/...
```

---

## Etapa A — Fundação do build

### A1. Converter para multi-módulo
- Criar `gradle/libs.versions.toml` com as versões acima.
- `settings.gradle.kts`: `pluginManagement` com repositórios (gradlePluginPortal, mavenCentral, google, compose dev), `include(":shared", ":server", ":client")`, manter `foojay-resolver`.
- Raiz `build.gradle.kts`: `plugins { kotlin("jvm") apply false; kotlin("plugin.serialization") apply false; id("org.jetbrains.compose") apply false; id("org.jetbrains.kotlin.plugin.compose") apply false; id("io.ktor.plugin") apply false }`.
- `shared`: kotlin jvm + serialization. `server`: kotlin jvm + serialization + `application` (mainClass `br.jss.filezire.server.ApplicationKt`). `client`: kotlin jvm + compose + compose compiler (mainClass `br.jss.filezire.client.MainKt`).
- Remover `src/` da raiz.
- **Verificação:** `.\gradlew.bat build` passa com módulos vazios.
- Commit: `Set up multi-module Gradle build (shared, server, client)`.

### A2. `.gitignore`
- Garantir `build/`, `.gradle/`, `.idea/workspace.xml`, `data/` (blobs locais), `*.local.conf`.

---

## Etapa B — Módulo `shared`

### B1. Enums e erros
- `Role { ADMIN, PUBLISHER, READER }`, `VersionStatus { DRAFT, PUBLISHED, DISCONTINUED }`, `FileRole { MAIN, ATTACHMENT }`.
- `ErrorCode` (enum): `INVALID_CREDENTIALS, ACCOUNT_LOCKED, ACCOUNT_DISABLED, PASSWORD_CHANGE_REQUIRED, UNAUTHORIZED, FORBIDDEN, NOT_FOUND, VALIDATION, DUPLICATE_CONFLICT, INVALID_STATE, HASH_MISMATCH, INSUFFICIENT_STORAGE, INTERNAL`.
- `@Serializable data class ApiError(val code: ErrorCode, val message: String, val details: Map<String, String> = emptyMap())`.

### B2. DTOs
- Auth: `LoginRequest(login, password)`, `TokenPair(accessToken, refreshToken, expiresInSeconds, user: UserDto)`, `RefreshRequest`, `ChangePasswordRequest(currentPassword, newPassword)`, `UserDto(id, login, displayName, role, mustChangePassword)`.
- Catálogo: `CategoryDto(id, name, slug, releaseNotesRequired)`, `ProductDto(id, categoryId, name, description)`, `VersionSummaryDto(id, number, status, publishedAt, publishedBy, duplicateWithReservation)`.
- Versão: `VersionCheckRequest(productId, number, files: List<FileDescriptor>)`, `FileDescriptor(name, sha256, size)`, `DuplicateConflict(type: NUMBER|CONTENT, productName, versionNumber, fileName?)`, `VersionCheckResponse(conflicts)`, `CreateVersionRequest(productId, number, files, reservation: ReservationDto?)`, `ReservationDto(note)`, `CreateVersionResponse(versionId, uploads: List<UploadTicket>)`, `UploadTicket(fileName, sha256, uploadId? /* null = blob já existente */, partSize)`, `ReleaseNotesDto(news, fixes, knownIssues, compatibility, freeText)`, `VersionDetailDto(..., files: List<VersionFileDto>, releaseNotes, reservationNote, reservationBy)`, `VersionFileDto(id, name, size, sha256, role)`.
- Upload: `UploadStatusDto(uploadId, size, partSize, receivedParts: List<Int>, status)`.

### B3. `SemVerComparator` (TDD)
- Testes: `2.10.0 > 2.9.1`; `1.0.0 > 1.0.0-rc1`; números não-SemVer retornam `null` (caller cai em data); `v2.3.1` aceita prefixo `v`.
- Commit: `Add shared DTOs, enums and SemVer comparator`.

---

## Etapa C — Servidor: infraestrutura

### C1. Config
- `Config.kt` lê de `application.conf` (HOCON) + variáveis de ambiente: `FILEZIRE_DB_URL/USER/PASSWORD`, `FILEZIRE_STORAGE_DIR`, `FILEZIRE_JWT_SECRET`, `FILEZIRE_ADMIN_LOGIN`, `FILEZIRE_ADMIN_PASSWORD`, `FILEZIRE_PART_SIZE` (padrão 8 MiB), `FILEZIRE_MIN_FREE_BYTES` (padrão 5 GiB), TLS opcional (`FILEZIRE_TLS_KEYSTORE`, `..._PASSWORD`, `..._ALIAS`).
- Falhar no boot com mensagem clara se `JWT_SECRET` ausente ou < 32 bytes.

### C2. Migração `V1__init.sql`
Tabelas da spec §4 (nomes em inglês, snake_case): `users, refresh_tokens, categories, products, versions, release_notes, release_notes_revisions, blobs, version_files, upload_sessions, subscriptions, default_subscriptions, notifications, audit_log`.
- `versions`: índice `(product_id, number)` **não único** (regra aplicada no serviço por causa da ressalva).
- `version_files`: `UNIQUE(version_id, blob_sha256)` (mesmo hash dentro da mesma versão bloqueia sempre).
- `release_notes.search tsvector GENERATED ALWAYS AS (to_tsvector('portuguese', ...)) STORED` + índice GIN (usado na Fase 3).
- Seed: as 4 categorias padrão (SO e SDK com `release_notes_required = true`).

### C3. `Database.kt` + `Tables.kt`
- Hikari + Flyway `migrate()` no boot; objetos Exposed espelhando as tabelas.
- `TestDb.kt` (test): sobe `EmbeddedPostgres` uma vez por JVM, cria um schema limpo por classe de teste, roda Flyway.
- Teste: migração aplica e as 4 categorias existem.

### C4. Erros e StatusPages
- `ApiException(status, code, message, details)`; `StatusPages` converte para `ApiError` JSON; exceções não mapeadas → 500 `INTERNAL` (log com stacktrace, resposta sem detalhes).
- Teste: rota de teste lançando `ApiException(404, NOT_FOUND)` retorna JSON esperado.
- Commit: `Add server config, schema migration and error handling`.

---

## Etapa D — Servidor: autenticação e RBAC

### D1. `PasswordHasher` (bcrypt, custo 12) — teste hash/verify.

### D2. `TokenService`
- Access JWT (HS256, 15 min) com claims `sub=userId`, `role`, `mcp` (must change password).
- Refresh token: 32 bytes aleatórios Base64URL; persistir só SHA-256 em `refresh_tokens`; validade 7 dias; **rotação** (uso revoga o antigo e emite novo); reuso de token revogado revoga todos os tokens do usuário.
- Testes: emissão/validação, expiração, rotação, detecção de reuso.

### D3. `AuthService` + `AuthRoutes`
- `POST /auth/login`: usuário inexistente/senha errada → 401 `INVALID_CREDENTIALS` (mesma mensagem); incrementa `failed_attempts`; no 5º erro grava `locked_until = now+15min` → 423 `ACCOUNT_LOCKED`; inativo → 403 `ACCOUNT_DISABLED`; sucesso zera contador.
- `POST /auth/refresh`, `POST /auth/logout` (revoga o refresh informado).
- `POST /auth/change-password`: exige senha atual; nova com mín. 10 caracteres; limpa `must_change_password`.
- Bootstrap: se não há nenhum ADMIN, cria a partir de `FILEZIRE_ADMIN_LOGIN/PASSWORD` com `must_change_password = true`.
- Endpoints mínimos de usuário para viabilizar testes e uso inicial (UI fica na Fase 3): `POST /admin/users` (cria com senha temporária), `PUT /admin/users/{id}` (perfil/ativo; desativar revoga refresh tokens), `GET /admin/users`.
- Testes de integração cobrindo cada caso acima.

### D4. `Rbac.kt`
- Plugin `Authentication` JWT + helper `fun Route.requireRole(vararg roles: Role, build: Route.() -> Unit)`.
- Token com `mcp=true` só acessa `/auth/change-password` e `/auth/logout` → demais 403 `PASSWORD_CHANGE_REQUIRED`.
- Teste: matriz de permissões da spec §5.4 para as rotas desta fase (Leitor recebe 403 em criar versão; Publicador recebe 403 em `/admin/*`).
- Commit(s): `Add password hashing and token service`, `Add auth routes with lockout`, `Add role-based access control`.

---

## Etapa E — Servidor: catálogo

### E1. `CatalogService` + rotas
- `GET /categories`, `GET /categories/{id}/products`, `GET /products/{id}/versions` (Leitor vê só PUBLISHED/DISCONTINUED; o autor também vê seus DRAFT), ordenação: `SemVerComparator` com fallback em `published_at` desc.
- Admin: `POST/PUT /categories`, `POST/PUT /products` (nome único por categoria → 409 `VALIDATION`).
- `GET /versions/{id}` → `VersionDetailDto`.
- Testes: listagem, ordenação mista SemVer/não-SemVer, visibilidade de rascunho, unicidade de produto.
- Commit: `Add catalog endpoints`.

---

## Etapa F — Servidor: armazenamento

### F1. `BlobStorage` (interface)
```kotlin
interface BlobStorage {
    fun partPath(uploadId: UUID, part: Int): Path          // área temporária
    fun finalize(uploadId: UUID, partCount: Int, expectedSha256: String): FinalizeResult // concatena, calcula hash, move
    fun open(sha256: String): Path
    fun exists(sha256: String): Boolean
    fun freeBytes(): Long
    fun discard(uploadId: UUID)
}
sealed interface FinalizeResult { data class Ok(val size: Long) : FinalizeResult; data class Mismatch(val actual: String) : FinalizeResult }
```

### F2. `FileSystemBlobStorage`
- Layout: `<root>/tmp/<uploadId>/<n>.part` e `<root>/blobs/<sha[0..2]>/<sha[2..4]>/<sha>`.
- `finalize`: concatena via `FileChannel.transferTo` calculando SHA-256 em streaming (`DigestOutputStream`) para `<root>/tmp/<uploadId>/assembled`, compara, `Files.move(ATOMIC_MOVE)` para o destino; se o destino já existe (corrida), descarta o temporário e retorna Ok.
- Testes (com `@TempDir`): finalize ok, mismatch, corrida com destino existente, layout de diretórios.
- Commit: `Add filesystem blob storage`.

---

## Etapa G — Servidor: versões, duplicidade e release notes

### G1. `DuplicateChecker` (TDD — núcleo do domínio)
```kotlin
fun check(productId: UUID, number: String, files: List<FileDescriptor>, excludeVersionId: UUID? = null): List<DuplicateConflict>
```
- NUMBER: existe versão não-DRAFT do mesmo produto com o mesmo `number` (comparação exata, trim, case-insensitive).
- CONTENT: para cada `sha256`, existe `version_files` ligado a versão não-DRAFT (qualquer produto) → conflito informando produto/versão/arquivo.
- Hash repetido dentro de `files` → lança `ApiException(400, VALIDATION)` (não é conflito "ressalvável").
- DISCONTINUED conta como existente.
- Testes: cada linha da tabela §5.1 da spec, incluindo "ambos", descontinuada e rascunho alheio (não conta).

### G2. `ReleaseNotesValidator`
- Se `category.release_notes_required`: `news` ou `fixes` não vazio (após trim). Limites de tamanho: cada campo ≤ 20 000 caracteres.
- Testes para categoria obrigatória/opcional.

### G3. `VersionService`
- `check(req)` → `VersionCheckResponse`.
- `create(user, req)`:
  1. valida número (não vazio, ≤ 64 chars, `[A-Za-z0-9._\-+ ]`), nomes de arquivo sanitizados (sem `\ / : * ? " < > |`, sem `..`, ≤ 255).
  2. roda `DuplicateChecker`; se houver conflitos e `reservation == null` → 409 `DUPLICATE_CONFLICT` com conflitos em `details`; se `reservation.note.trim().length < 20` → 400 `VALIDATION`.
  3. cria `versions` (DRAFT, com campos de ressalva se houver) + `release_notes` vazio.
  4. para cada arquivo: se `blobs` já tem o sha → cria `version_files` direto (`uploadId = null` no ticket); senão verifica `freeBytes() - size >= MIN_FREE_BYTES` (senão 507 `INSUFFICIENT_STORAGE`) e cria `upload_sessions` (expira em 7 dias).
  5. registra `audit_log` (`VERSION_CREATED`, e `DUPLICATE_RESERVATION` se houver).
- `saveReleaseNotes(user, versionId, dto)`: só autor (ou Admin) e só em DRAFT nesta fase.
- `publish(user, versionId)` — em transação com `SELECT ... FOR UPDATE` na linha do produto:
  1. status DRAFT, senão 409 `INVALID_STATE`.
  2. todas as `upload_sessions` da versão `COMPLETED` e todos os `version_files` com blob existente.
  3. `ReleaseNotesValidator`.
  4. `DuplicateChecker` de novo (excluindo a própria versão); conflitos novos sem ressalva → 409 `DUPLICATE_CONFLICT`.
  5. status PUBLISHED, `published_by/at`; `audit_log VERSION_PUBLISHED`. (Criação de `notifications` entra na Fase 2 — deixar ponto de extensão `PublicationListener`.)
- Rotas: `POST /versions/check`, `POST /versions`, `PUT /versions/{id}/release-notes`, `POST /versions/{id}/publish` (Publicador/Admin).
- Testes de integração: fluxo feliz; conflito sem/ com ressalva; nota curta; publicar sem upload concluído; publicar sem release notes em SO; **publicação concorrente** (duas coroutines publicando mesmo número com ressalvas distintas da 1ª sem ressalva → uma 200, outra 409).
- Commits: `Add duplicate checker`, `Add release notes validation`, `Add version create/publish flow`.

---

## Etapa H — Servidor: upload em partes e download

### H1. `UploadService` + rotas
- `GET /uploads/{id}` → `UploadStatusDto` (dono ou Admin).
- `PUT /uploads/{id}/parts/{n}`: header `X-Part-Sha256`; corpo binário; `n` em `0 until ceil(size/partSize)`; tamanho exato (última parte pode ser menor); grava em arquivo temporário, confere hash da parte → 400 `HASH_MISMATCH` se divergir; idempotente (reenviar parte já recebida com mesmo hash = 200); marca bit em `received_parts`.
- `POST /uploads/{id}/complete`: todas as partes presentes senão 409 `INVALID_STATE`; `BlobStorage.finalize`; Ok → insere `blobs` (ON CONFLICT DO NOTHING) + `version_files`, sessão `COMPLETED`; Mismatch → sessão `DISCARDED`, partes apagadas, 422 `HASH_MISMATCH`.
- Configurar limite de corpo por requisição para `partSize + margem`; timeouts adequados.
- Testes: envio fora de ordem, reenvio idempotente, parte com hash errado, complete com falta de parte, complete com hash final errado, upload por outro usuário → 403.

### H2. Download
- `GET /files/{versionFileId}`: autenticado; versão PUBLISHED/DISCONTINUED (ou DRAFT para autor/Admin); responde com `LocalFileContent` + plugin `PartialContent` (Range) + `Content-Disposition` com nome sanitizado + header `X-Sha256`.
- Testes: download completo, Range parcial, 404 para inexistente, 403 para rascunho alheio.
- Commits: `Add chunked resumable upload`, `Add ranged file download`.

### H3. `Application.kt`
- Monta plugins (ContentNegotiation JSON, StatusPages, Authentication, PartialContent, CallLogging, DefaultHeaders), rotas, bootstrap do admin; Netty com HTTPS se keystore configurado, senão HTTP com aviso no log ("somente para desenvolvimento").
- Teste de fumaça: `GET /health` → 200.
- **Verificação da etapa:** `.\gradlew.bat :server:test` verde; `.\gradlew.bat :server:run` com Postgres local e `curl` em `/health`.

---

## Etapa I — Cliente: base e autenticação

### I1. `ApiClient` (Ktor client, engine CIO)
- `ContentNegotiation` JSON, `HttpTimeout` (request infinito para partes, connect 15 s), plugin `Auth` bearer com `refreshTokens { }` chamando `/auth/refresh` (refresh transparente durante uploads longos).
- Converte respostas de erro em `ApiFailure(code, message, details)` (exceção tipada).
- Configuração da URL do servidor + opção de CA interna (arquivo `.cer`/`.pem` → `TrustManager` combinando com o padrão da JVM).
- Testes com `MockEngine`: refresh automático em 401, mapeamento de erro.

### I2. `TokenStore`
- Interface; `WindowsCredentialStore` via JNA (`Advapi32` `CredWrite/CredRead/CredDelete`, target `FileZire:<serverUrl>`) guarda o refresh token; `InMemoryTokenStore` para testes.
- Configurações não sensíveis (URL do servidor, CA) em `%APPDATA%\FileZire\settings.json`.

### I3. Login e troca de senha
- `LoginViewModel` (StateFlow): estados Idle/Loading/Error(msg)/MustChangePassword/LoggedIn; mensagens PT-BR por `ErrorCode` (ex.: `ACCOUNT_LOCKED` → "Conta bloqueada por 15 minutos após várias tentativas").
- Telas: `ServerSetupScreen` (primeiro uso: URL + CA opcional), `LoginScreen`, `ChangePasswordScreen`.
- Auto-login com refresh token salvo.
- Testes de ViewModel com API fake.
- Commit: `Add client API layer and login flow`.

---

## Etapa J — Cliente: navegação e detalhe

### J1. `BrowseViewModel` + `BrowseScreen`
- Layout 2 painéis: árvore Categoria → Produto à esquerda (usar `weight(1f)`, lição do SetFlagTeng), lista de versões à direita com selos ⚠ (ressalva) e ⛔ (descontinuada).
- Botão "Nova versão" visível só para Publicador/Admin.

### J2. `VersionDetailViewModel` + `VersionDetailScreen`
- Cabeçalho (produto, versão, status, publicado por/em), bloco de ressalva (observação, quem, quando), release notes estruturado (renderização Markdown simples do texto livre), lista de arquivos (nome, tamanho legível, SHA-256 copiável, botão Baixar).
- Commit: `Add browse and version detail screens`.

---

## Etapa K — Cliente: motor de transferência

### K1. `FileHasher`
- SHA-256 streaming com buffer 1 MiB em `Dispatchers.IO`, emitindo progresso (`Flow<HashProgress>`), cancelável.
- Teste: hash de arquivo conhecido; cancelamento.

### K2. `TransferQueueStore`
- Persiste em `%APPDATA%\FileZire\transfers.json` a lista de transferências (tipo, caminho local, uploadId/fileId, sha256, tamanho, partes confirmadas, status) — escrita atômica (arquivo temporário + move).

### K3. `UploadEngine`
- Para cada ticket com `uploadId`: `GET /uploads/{id}` → partes faltantes; envia até 3 partes em paralelo (`Semaphore(3)`), lendo do arquivo por `FileChannel` posicionado, calculando hash da parte, header `X-Part-Sha256`.
- Retry por parte com backoff exponencial 1 s → 60 s (jitter), infinito enquanto erro for de rede; erro 4xx não recuperável → falha da transferência.
- Ao fim: `POST /complete`; em `HASH_MISMATCH` refaz o upload inteiro uma vez (nova sessão via endpoint de reabrir — **adicionar** `POST /uploads/{id}/restart` no servidor, que zera partes e reabre a sessão DISCARDED), na segunda falha → erro explícito.
- Progresso agregado (bytes confirmados / total, velocidade, ETA) via `StateFlow`.
- Na inicialização do cliente: retoma transferências pendentes do `TransferQueueStore`.
- Testes com servidor fake (MockEngine): queda no meio + retomada, parte rejeitada, mismatch final + restart.

### K4. `DownloadEngine`
- Baixa para `<destino>.part` com `Range: bytes=<tamanhoAtual>-`; retry com backoff; ao fim confere SHA-256 com `X-Sha256` → renomeia; divergente → apaga e reporta.
- Testes: retomada por Range, hash divergente.

### K5. `TransfersScreen`
- Lista com progresso, velocidade, ETA, pausar/retomar/cancelar.
- Commits: `Add file hasher and transfer queue`, `Add resumable upload engine`, `Add resumable download engine`, `Add transfers screen`.

---

## Etapa L — Cliente: assistente de upload

### L1. `UploadWizardViewModel` + telas (5 passos)
1. **Dados:** categoria/produto (pré-selecionados do contexto), número da versão.
2. **Arquivos e checagem:** seleção (diálogo nativo `FileDialog`/`JFileChooser` multi-seleção), cálculo de hash com progresso, `POST /versions/check`. Se conflitos: painel vermelho listando cada um ("Versão 2.3.1 já existe neste produto", "Arquivo idêntico a SO Terminal X v2.3.0 / imagem.zip") + ações **Cancelar** / **Marcar duplicidade com ressalva** (abre campo de observação, contador mín. 20).
3. **Release notes:** formulário (Novidades, Correções, Problemas conhecidos, Compatibilidade, Texto livre); indicação de obrigatoriedade conforme categoria; "Salvar rascunho".
4. **Envio:** `POST /versions` → enfileira tickets no `UploadEngine`; mostra progresso; o usuário pode fechar o assistente e acompanhar em Transferências.
5. **Publicar:** habilitado quando todos os uploads concluídos e release notes válido; `POST /publish`; trata `DUPLICATE_CONFLICT` tardio reabrindo o painel de ressalva.
- Testes de ViewModel: transições de passo, bloqueio sem ressalva, validação de observação, conflito tardio na publicação.
- Commit: `Add upload wizard`.

### L2. `Main.kt` e navegação
- Janela única com navegação simples (sealed `Screen`), barra superior com usuário logado, "Transferências", "Sair".
- **Verificação da etapa:** `.\gradlew.bat :client:test` verde; `.\gradlew.bat :client:run` contra servidor local.

---

## Etapa M — Verificação final da Fase 1

1. `.\gradlew.bat build` (todos os testes verdes).
2. Roteiro manual com servidor local (PostgreSQL local ou embedded via task `:server:runDev` que sobe embedded-postgres — **adicionar** esta task para facilitar dev sem instalar Postgres):
   - login com admin inicial → troca de senha obrigatória;
   - criar Publicador e Leitor via `POST /admin/users` (curl) — UI na Fase 3;
   - Publicador: nova versão SO com arquivo ≥ 5 GB; desligar a rede no meio; religar; upload retoma; publicar;
   - tentar mesma versão → bloqueio; marcar ressalva → publica com selo ⚠;
   - Leitor: navegar, baixar, interromper e retomar download, ver "✔ íntegro";
   - Leitor não vê botão "Nova versão" e recebe 403 se chamar a API diretamente.
3. Registrar resultado do roteiro no PR/commit final.

## Riscos e decisões registradas

- **Sem Docker:** testes usam embedded-postgres (binário PostgreSQL baixado pelo zonky na 1ª execução — requer acesso ao Maven Central).
- **Notificações:** `PublicationListener` deixado como ponto de extensão para a Fase 2.
- **Endpoint extra** `POST /uploads/{id}/restart` e task `:server:runDev` não estavam na spec; são detalhes de implementação da retomada e do ambiente de desenvolvimento.
- **Versões de bibliotecas:** confirmar a última estável compatível com Kotlin 2.2.21 ao criar o version catalog.
