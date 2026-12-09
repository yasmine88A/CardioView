package ma.emsi.cardioview.backend.suivi;

import ma.emsi.cardioview.backend.domain.ExecutionSnapshot;
import ma.emsi.cardioview.backend.domain.SourceType;

/** Transition déjà commitée, y compris une fin sans nouveau BPM. */
public record SuiviState(long executionId, long operatorId, SourceType source, ExecutionSnapshot snapshot) { }
