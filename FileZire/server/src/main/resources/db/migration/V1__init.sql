-- FileZire: esquema inicial (spec §4)

CREATE TABLE users (
    id                   UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    login                VARCHAR(64)  NOT NULL,
    display_name         VARCHAR(128) NOT NULL,
    password_hash        VARCHAR(100) NOT NULL,
    role                 VARCHAR(16)  NOT NULL CHECK (role IN ('ADMIN', 'PUBLISHER', 'READER')),
    active               BOOLEAN      NOT NULL DEFAULT TRUE,
    must_change_password BOOLEAN      NOT NULL DEFAULT TRUE,
    failed_attempts      INT          NOT NULL DEFAULT 0,
    locked_until         TIMESTAMPTZ,
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX ux_users_login ON users (lower(login));

CREATE TABLE refresh_tokens (
    id         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id    UUID        NOT NULL REFERENCES users (id),
    token_hash CHAR(64)    NOT NULL UNIQUE,
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_refresh_tokens_user ON refresh_tokens (user_id);

CREATE TABLE categories (
    id                     UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name                   VARCHAR(128) NOT NULL,
    slug                   VARCHAR(64)  NOT NULL UNIQUE,
    release_notes_required BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at             TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX ux_categories_name ON categories (lower(name));

CREATE TABLE products (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    category_id UUID         NOT NULL REFERENCES categories (id),
    name        VARCHAR(128) NOT NULL,
    description TEXT         NOT NULL DEFAULT '',
    active      BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX ux_products_category_name ON products (category_id, lower(name));

CREATE TABLE versions (
    id                    UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    product_id            UUID        NOT NULL REFERENCES products (id),
    number                VARCHAR(64) NOT NULL,
    status                VARCHAR(16) NOT NULL CHECK (status IN ('DRAFT', 'PUBLISHED', 'DISCONTINUED')),
    created_by            UUID        NOT NULL REFERENCES users (id),
    created_at            TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_activity_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    published_by          UUID REFERENCES users (id),
    published_at          TIMESTAMPTZ,
    duplicate_reservation BOOLEAN     NOT NULL DEFAULT FALSE,
    reservation_note      TEXT,
    reservation_by        UUID REFERENCES users (id),
    reservation_at        TIMESTAMPTZ,
    discontinued_reason   TEXT,
    discontinued_by       UUID REFERENCES users (id),
    discontinued_at       TIMESTAMPTZ
);
-- Não é UNIQUE: a "duplicidade com ressalva" permite repetir o número (regra no serviço).
CREATE INDEX ix_versions_product_number ON versions (product_id, lower(number));

CREATE TABLE release_notes (
    version_id    UUID PRIMARY KEY REFERENCES versions (id) ON DELETE CASCADE,
    news          TEXT NOT NULL DEFAULT '',
    fixes         TEXT NOT NULL DEFAULT '',
    known_issues  TEXT NOT NULL DEFAULT '',
    compatibility TEXT NOT NULL DEFAULT '',
    free_text     TEXT NOT NULL DEFAULT '',
    revision      INT  NOT NULL DEFAULT 0,
    search        TSVECTOR GENERATED ALWAYS AS (
        to_tsvector('portuguese', news || ' ' || fixes || ' ' || known_issues || ' ' || compatibility || ' ' || free_text)
    ) STORED
);
CREATE INDEX ix_release_notes_search ON release_notes USING GIN (search);

CREATE TABLE release_notes_revisions (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    version_id       UUID        NOT NULL REFERENCES versions (id) ON DELETE CASCADE,
    revision         INT         NOT NULL,
    previous_content TEXT        NOT NULL, -- JSON do ReleaseNotesDto anterior
    edited_by        UUID        NOT NULL REFERENCES users (id),
    edited_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    reason           TEXT        NOT NULL,
    UNIQUE (version_id, revision)
);

-- Conteúdo físico, endereçado por SHA-256 (uma única cópia por conteúdo).
CREATE TABLE blobs (
    sha256     CHAR(64)    PRIMARY KEY,
    size       BIGINT      NOT NULL,
    path       TEXT        NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Arquivo lógico de uma versão. Criado já na criação do rascunho; o blob pode ainda não existir
-- (upload pendente). Na publicação exige-se que todos os blobs existam.
CREATE TABLE version_files (
    id         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    version_id UUID         NOT NULL REFERENCES versions (id) ON DELETE CASCADE,
    sha256     CHAR(64)     NOT NULL,
    size       BIGINT       NOT NULL,
    name       VARCHAR(255) NOT NULL,
    role       VARCHAR(16)  NOT NULL CHECK (role IN ('MAIN', 'ATTACHMENT')),
    UNIQUE (version_id, sha256)
);
CREATE INDEX ix_version_files_sha256 ON version_files (sha256);

CREATE TABLE upload_sessions (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    version_file_id UUID        NOT NULL UNIQUE REFERENCES version_files (id) ON DELETE CASCADE,
    user_id         UUID        NOT NULL REFERENCES users (id),
    sha256          CHAR(64)    NOT NULL,
    size            BIGINT      NOT NULL,
    part_size       BIGINT      NOT NULL,
    part_count      INT         NOT NULL,
    status          VARCHAR(16) NOT NULL CHECK (status IN ('OPEN', 'COMPLETED', 'DISCARDED')),
    restarts        INT         NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at      TIMESTAMPTZ NOT NULL
);

CREATE TABLE upload_parts (
    upload_id   UUID        NOT NULL REFERENCES upload_sessions (id) ON DELETE CASCADE,
    part_no     INT         NOT NULL,
    sha256      CHAR(64)    NOT NULL,
    size        BIGINT      NOT NULL,
    received_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (upload_id, part_no)
);

CREATE TABLE subscriptions (
    user_id     UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    category_id UUID NOT NULL REFERENCES categories (id) ON DELETE CASCADE,
    PRIMARY KEY (user_id, category_id)
);

CREATE TABLE default_subscriptions (
    category_id UUID PRIMARY KEY REFERENCES categories (id) ON DELETE CASCADE
);

CREATE TABLE notifications (
    id         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id    UUID        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    version_id UUID        NOT NULL REFERENCES versions (id) ON DELETE CASCADE,
    type       VARCHAR(16) NOT NULL CHECK (type IN ('PUBLISHED', 'DISCONTINUED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    read_at    TIMESTAMPTZ
);
CREATE INDEX ix_notifications_user_unread ON notifications (user_id) WHERE read_at IS NULL;

CREATE TABLE audit_log (
    id          BIGSERIAL PRIMARY KEY,
    user_id     UUID REFERENCES users (id),
    action      VARCHAR(64) NOT NULL,
    target_type VARCHAR(32),
    target_id   VARCHAR(64),
    details     TEXT, -- JSON
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_audit_log_created ON audit_log (created_at);

-- Categorias iniciais
INSERT INTO categories (name, slug, release_notes_required) VALUES
    ('Sistema Operacional', 'sistema-operacional', TRUE),
    ('SDK', 'sdk', TRUE),
    ('Manual', 'manual', FALSE),
    ('Informação Técnica', 'informacao-tecnica', FALSE);
