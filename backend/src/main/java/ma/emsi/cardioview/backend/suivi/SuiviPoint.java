package ma.emsi.cardioview.backend.suivi;

import ma.emsi.cardioview.backend.domain.EtatExecution;
import ma.emsi.cardioview.backend.domain.SourceType;

import java.math.BigDecimal;

/** Point issu du pilotage, dont la position a été validée et commitée. */
public record SuiviPoint(long executionId, long operatorId, SourceType source, int position, EtatExecution etat,
                         int index, BigDecimal elapsedSeconds, BigDecimal bpm) { }
