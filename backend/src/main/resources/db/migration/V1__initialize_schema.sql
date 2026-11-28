-- Flyway crée le schéma cardioview et sa table de suivi des migrations.
-- Pas de tables métier avant la validation UML / PostgreSQL (3.4 et 3.5).
COMMENT ON SCHEMA cardioview IS 'CardioView - schema metier, initialise en section 3.1';
