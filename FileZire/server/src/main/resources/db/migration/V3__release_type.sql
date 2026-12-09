-- Produção ou Teste. Versões já existentes ficam como Produção; o Admin pode reclassificar com motivo.
ALTER TABLE versions ADD COLUMN release_type VARCHAR(16) NOT NULL DEFAULT 'PRODUCTION'
    CHECK (release_type IN ('PRODUCTION', 'TEST'));
