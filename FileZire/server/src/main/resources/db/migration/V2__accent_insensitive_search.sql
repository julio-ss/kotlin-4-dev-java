-- Busca sem diferenciar acentos ("impressao" encontra "impressão"), sem depender da extensão unaccent.
CREATE FUNCTION fz_normalize(t TEXT) RETURNS TEXT
    LANGUAGE sql IMMUTABLE PARALLEL SAFE
AS $$ SELECT translate(lower(t), 'áàâãäåéèêëíìîïóòôõöúùûüçñ', 'aaaaaaeeeeiiiiooooouuuucn') $$;

DROP INDEX ix_release_notes_search;
ALTER TABLE release_notes DROP COLUMN search;
ALTER TABLE release_notes ADD COLUMN search TSVECTOR GENERATED ALWAYS AS (
    to_tsvector('portuguese', fz_normalize(news || ' ' || fixes || ' ' || known_issues || ' ' || compatibility || ' ' || free_text))
) STORED;
CREATE INDEX ix_release_notes_search ON release_notes USING GIN (search);
