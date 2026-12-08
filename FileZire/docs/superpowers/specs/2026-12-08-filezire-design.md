# FileZire — Design

Data: 2026-12-08
Status: aprovado em brainstorming, aguardando revisão da spec

## 1. Objetivo

Ferramenta para Windows que gerencia um repositório central (servidor na rede, configurado posteriormente) onde usuários autenticados disponibilizam arquivos grandes — imagens de Sistema Operacional, SDKs, manuais e informações técnicas — com versionamento, release notes estruturado, bloqueio de duplicidade e notificações por categoria.

## 2. Requisitos

| # | Requisito |
|---|---|
| R1 | Acesso somente por login criado pelo Administrador. |
| R2 | Perfis: **Administrador**, **Publicador**, **Leitor**. |
| R3 | Arquivos organizados em Categoria → Produto → Versão → Arquivos. |
| R4 | Release notes em formulário estruturado; obrigatório para categorias SO e SDK, opcional nas demais. |
| R5 | Bloquear duplicidade por número de versão (no produto) **e** por conteúdo (SHA-256, em todo o repositório). |
| R6 | Duplicidade pode ser liberada pelo usuário marcando "Duplicidade com ressalva" com observação obrigatória. |
| R7 | Versão publicada é imutável; só o Admin pode descontinuá-la (com motivo). Admin pode corrigir o texto do release notes, mantendo histórico. |
| R8 | Usuários escolhem as categorias das quais recebem notificação; notificação dentro da ferramenta + notificação nativa do Windows. |
| R9 | Projetar para o cenário exigente: arquivos > 20 GB, > 100 usuários, servidor Windows ou Linux, acesso interno e externo (VPN/internet). |

## 3. Arquitetura

Monorepo Gradle com três módulos:

- `shared` — DTOs e enums (kotlinx.serialization), códigos de erro.
- `server` — Ktor + PostgreSQL (Exposed) + armazenamento de blobs em disco endereçado por SHA-256.
- `client` — Compose Desktop, empacotado como MSI (mesmo padrão do projeto SetFlagTeng).

```
┌───────────────────────── Cliente Windows (MSI) ─────────────────────────┐
│ Compose Desktop · ícone na bandeja · notificações nativas               │
│ Telas: Login · Navegar · Detalhe da versão · Upload · Transferências ·  │
│        Novidades · Preferências · Admin                                 │
│ Motor de transferência: upload/download em partes, retomável, fila      │
└──────────────┬──────────────────────────────────────┬───────────────────┘
               │ HTTPS (REST + JSON)                  │ WebSocket /events
┌──────────────▼──────────────────────────────────────▼───────────────────┐
│ Servidor Ktor                                                           │
│ Auth (JWT + refresh, bcrypt) · RBAC                                     │
│ Catálogo · Uploads em partes · Duplicidade · Publicação                 │
│ Notificações · Auditoria · Limpeza agendada                             │
└──────────────┬──────────────────────────────────────┬───────────────────┘
        PostgreSQL (metadados, busca textual)   Disco: blobs/ab/cd/<sha256>
```

- Armazenamento acessado pela interface `BlobStorage`; implementação inicial em sistema de arquivos, trocável por S3/MinIO no futuro.
- Servidor distribuído como JAR único e imagem Docker; TLS por certificado PKCS12 configurável ou proxy reverso.
- Busca em release notes via full-text search do PostgreSQL.

## 4. Modelo de dados

```
User                 id, login (único), nomeExibicao, senhaHash (bcrypt), perfil {ADMIN|PUBLICADOR|LEITOR},
                     ativo, deveTrocarSenha, tentativasFalhas, bloqueadoAte, criadoEm
RefreshToken         id, userId, hash, expiraEm, revogadoEm
Category             id, nome, slug, releaseNotesObrigatorio
Product              id, categoryId, nome (único por categoria), descricao, ativo
Version              id, productId, numeroVersao, status {RASCUNHO|PUBLICADA|DESCONTINUADA},
                     criadoPor, publicadoPor, publicadoEm,
                     duplicidadeRessalva, observacaoRessalva, ressalvaPor, ressalvaEm,
                     motivoDescontinuacao, descontinuadoPor, descontinuadoEm
ReleaseNotes         versionId (1:1), novidades, correcoes, problemasConhecidos, compatibilidade,
                     textoLivre (Markdown), revisaoAtual, tsvector de busca
ReleaseNotesRevision versionId, revisao, conteudoAnterior (JSON), editadoPor, editadoEm, motivo
Blob                 sha256 (PK), tamanho, caminho, criadoEm
VersionFile          id, versionId, blobSha256, nomeArquivo, papel {PRINCIPAL|ANEXO}
UploadSession        id, userId, versionId, nomeArquivo, sha256Esperado, tamanho, tamanhoParte,
                     partesRecebidas (bitset), status {ABERTA|CONCLUIDA|DESCARTADA}, expiraEm
Subscription         userId, categoryId (PK composta)
DefaultSubscription  categoryId (assinaturas padrão para novos usuários)
Notification         id, userId, versionId, tipo {PUBLICADA|DESCONTINUADA}, criadaEm, lidaEm
AuditLog             id, userId, acao, alvoTipo, alvoId, detalhes (JSON), em
```

Categorias iniciais: Sistema Operacional (release notes obrigatório), SDK (obrigatório), Manual (opcional), Informação Técnica (opcional). O Admin pode criar outras.

## 5. Regras de negócio

### 5.1 Duplicidade

Verificada em `POST /versions/check` (antes do envio) e novamente em `POST /versions/{id}/publish`, sob lock transacional.

| Situação | Padrão | Com ressalva |
|---|---|---|
| `numeroVersao` já existe no mesmo produto (qualquer status exceto RASCUNHO) | Bloqueia; mostra a versão existente | Permitido; versão recebe selo ⚠ |
| SHA-256 de um arquivo já existe em qualquer versão não-RASCUNHO | Bloqueia; mostra produto/versão/arquivo onde existe | Permitido; `VersionFile` aponta para o `Blob` existente (sem nova cópia) |
| Ambos | Bloqueia; lista os dois conflitos | Uma ressalva cobre ambos |
| Mesmo hash repetido dentro da mesma versão | Bloqueia sempre | Não aplicável |

- Ressalva só pode ser marcada por Publicador ou Admin; observação obrigatória com no mínimo 20 caracteres.
- Versões DESCONTINUADAS continuam contando para duplicidade.

### 5.2 Ciclo de vida da versão

```
RASCUNHO ──publish──► PUBLICADA ──descontinuar (Admin + motivo)──► DESCONTINUADA
```

Condições de `publish`: todos os arquivos com upload concluído e hash verificado; release notes válido (campos obrigatórios preenchidos quando a categoria exige — ao menos "Novidades" ou "Correções" não vazios); duplicidade inexistente ou ressalvada. A transição e a criação das notificações ocorrem na mesma transação.

- PUBLICADA é imutável quanto a arquivos, número e metadados.
- Exceção: Admin pode editar o texto do release notes; cada edição grava uma `ReleaseNotesRevision` com conteúdo anterior e motivo. A tela de detalhe exibe "editado em … por …" e o histórico.
- Rascunhos sem atividade por 7 dias são apagados pela limpeza agendada.

### 5.3 Ordenação de versões

Ordenação por SemVer quando o número for compatível (`2.10.0 > 2.9.1`); caso contrário, por `publicadoEm`.

### 5.4 Permissões

| Ação | Leitor | Publicador | Admin |
|---|---|---|---|
| Navegar, buscar, baixar, assinar notificações | ✔ | ✔ | ✔ |
| Criar versão, enviar arquivos, publicar, marcar ressalva | | ✔ | ✔ |
| Gerenciar usuários, categorias e produtos, descontinuar versão, editar release notes publicado, ver auditoria | | | ✔ |

Permissões são verificadas no servidor em todas as rotas; o cliente apenas oculta ações indisponíveis.

## 6. Fluxos

### 6.1 Upload

1. Cliente: Categoria → Produto → Nova versão; informa número e seleciona arquivos.
2. Cliente calcula SHA-256 local de cada arquivo (com progresso).
3. `POST /versions/check` com produto, número e hashes → lista de conflitos. Em caso de conflito, o usuário cancela ou marca ressalva com observação.
4. `POST /versions` cria RASCUNHO e registra arquivos; blobs já existentes são vinculados; para blobs novos o servidor abre `UploadSession` (verifica espaço em disco antes; `507` se insuficiente).
5. Envio em partes de 8 MB via `PUT /uploads/{id}/parts/{n}`, até 3 em paralelo, com hash por parte. Estado da fila persistido em disco no cliente; `GET /uploads/{id}` informa partes faltantes para retomada.
6. Ao concluir, servidor concatena, recalcula SHA-256 e move para `blobs/`. Hash divergente → sessão descartada; cliente reenvia automaticamente uma vez.
7. Usuário preenche release notes (rascunho salvo a qualquer momento).
8. `POST /versions/{id}/publish` revalida e publica.

### 6.2 Download

`GET /files/{id}` com suporte a `Range`; cliente verifica SHA-256 ao final e indica integridade. Downloads usam a mesma fila de transferências (pausar/retomar).

### 6.3 Notificações

- Usuário marca categorias assinadas em Preferências (novos usuários recebem as `DefaultSubscription`).
- Ao publicar ou descontinuar uma versão, o servidor cria `Notification` para cada assinante da categoria e envia evento pelo WebSocket `/events` aos conectados.
- Cliente exibe toast nativo do Windows ("Nova versão: <produto> <versão> — por <usuário>"); clique abre o detalhe; ícone da bandeja mostra contagem de não lidas.
- Ao (re)conectar, cliente consulta `GET /notifications?unread=true` e mostra resumo.
- Cliente inicia com o Windows minimizado na bandeja (configurável).

### 6.4 Telas do cliente

Login (com troca obrigatória de senha no primeiro acesso) · Navegar (árvore Categoria/Produto, lista de versões com selos ⚠/⛔, busca) · Detalhe da versão · Assistente de upload · Transferências · Novidades · Preferências · Admin (usuários, categorias, produtos, descontinuação, auditoria).

## 7. API (resumo)

```
POST   /auth/login                 POST /auth/refresh            POST /auth/logout
POST   /auth/change-password
GET    /categories                 POST/PUT /categories (Admin)
GET    /categories/{id}/products   POST /products
GET    /products/{id}/versions     GET  /versions/{id}
POST   /versions/check             POST /versions                POST /versions/{id}/publish
POST   /versions/{id}/discontinue (Admin)
PUT    /versions/{id}/release-notes (rascunho: dono; publicada: Admin + motivo)
GET    /versions/{id}/release-notes/revisions
GET    /search?q=
GET    /uploads/{id}               PUT  /uploads/{id}/parts/{n}  POST /uploads/{id}/complete
GET    /files/{id}                 (Range)
GET    /subscriptions              PUT  /subscriptions
GET    /notifications?unread=      POST /notifications/{id}/read POST /notifications/read-all
WS     /events
GET/POST/PUT /admin/users          GET  /admin/audit
```

Erros no formato `{ "codigo": "...", "mensagem": "...", "detalhes": {...} }`; o cliente exibe a mensagem em português.

## 8. Segurança

- HTTPS obrigatório; cliente permite importar CA interna.
- Senhas com bcrypt; JWT de acesso (15 min) + refresh token (7 dias, rotativo, armazenado no Windows Credential Manager).
- Bloqueio de 15 min após 5 tentativas de login falhas.
- Desativar usuário revoga todos os refresh tokens imediatamente.
- Admin inicial criado no primeiro boot a partir de variáveis de ambiente.
- Nomes de arquivo sanitizados; armazenamento físico só por hash.
- Auditoria de login, upload, publicação, ressalva, edição de release notes, descontinuação e ações administrativas.

## 9. Tratamento de erros

| Falha | Comportamento |
|---|---|
| Queda de rede na transferência | Retry com backoff exponencial (1 s → 60 s); retoma da última parte confirmada |
| Hash final divergente | Sessão descartada; reenvio automático uma vez; depois erro explícito |
| Disco cheio no servidor | Verificação antes da sessão; `507` com mensagem clara |
| Publicação concorrente da mesma versão | Revalidação sob lock; segundo recebe conflito com opção de ressalva |
| Token expira durante upload | Refresh transparente |
| WebSocket cai | Reconexão automática + busca de não lidas |
| Rascunhos/sessões abandonados | Limpeza diária: sessões expiradas, rascunhos inativos > 7 dias, blobs órfãos > 24 h |

## 10. Testes

- **Servidor — unidade:** duplicidade, ressalva, ciclo de vida, ordenação SemVer, permissões.
- **Servidor — integração:** `ktor-server-test-host` + PostgreSQL real via embedded-postgres (zonky; não exige Docker): upload em partes, retomada, hash divergente, publicação concorrente, RBAC por rota, descontinuação, notificações e WebSocket.
- **Cliente — unidade:** ViewModels e motor de transferência contra servidor fake, com quedas de conexão e partes corrompidas.
- **E2E manual (roteiro):** instalar MSI → login → upload de arquivo de 10 GB → derrubar rede → retomar → publicar → notificação recebida por outro usuário.

## 11. Fases de entrega

1. **Base:** `shared` + `server` (auth, catálogo, upload em partes, duplicidade, publicação) + cliente com login, navegação, upload e download.
2. **Notificações:** WebSocket, bandeja, toast nativo, preferências.
3. **Admin e acabamento:** telas administrativas, auditoria, histórico de release notes, busca, empacotamento MSI e Docker.

Cada fase terá seu próprio plano de implementação.

## 12. Fora de escopo

- Notificação por e-mail.
- Permissões por categoria (controle fino).
- Replicação/armazenamento em nuvem (prevista apenas a interface `BlobStorage`).
- Interface web.
