-- Une ligne historique conserve son index, son temps et son numéro de ligne CSV.
ALTER TABLE cardioview.execution
    ADD CONSTRAINT uk_execution_id_seance_mode UNIQUE (id, seance_id, mode);

ALTER TABLE cardioview.mesure
    ADD COLUMN source varchar(16) NOT NULL DEFAULT 'IMPORTED',
    ADD COLUMN execution_id bigint,
    ALTER COLUMN csv_line_number DROP NOT NULL,
    DROP CONSTRAINT fk_mesure_seance,
    DROP CONSTRAINT uk_mesure_seance_index,
    DROP CONSTRAINT uk_mesure_seance_temps,
    ADD CONSTRAINT fk_mesure_seance_source FOREIGN KEY (seance_id, source)
        REFERENCES cardioview.seance (id, source),
    ADD CONSTRAINT fk_mesure_execution_source FOREIGN KEY (execution_id, seance_id, source)
        REFERENCES cardioview.execution (id, seance_id, mode),
    ADD CONSTRAINT ck_mesure_provenance CHECK (
        (source = 'IMPORTED' AND execution_id IS NULL AND csv_line_number IS NOT NULL)
        OR (source = 'SIMULATED' AND execution_id IS NOT NULL AND csv_line_number IS NULL)),
    ADD CONSTRAINT uk_mesure_seance_index UNIQUE NULLS NOT DISTINCT (seance_id, index_mesure, execution_id),
    ADD CONSTRAINT uk_mesure_seance_temps UNIQUE NULLS NOT DISTINCT (seance_id, elapsed_seconds, execution_id);

CREATE INDEX ix_mesure_execution ON cardioview.mesure (execution_id) WHERE execution_id IS NOT NULL;
