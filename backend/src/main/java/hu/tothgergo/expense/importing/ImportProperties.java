package hu.tothgergo.expense.importing;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings of the import ({@code expense.import.*}).
 *
 * @param partLines    lines per stored part, which is also the unit of one worker transaction
 * @param staleAfter   a RUNNING job whose heartbeat is older than this is taken over by another instance
 * @param maxAttempts  after this many attempts a job is marked FAILED
 * @param partDelay    artificial pause after each part, only for the recovery experiment (0 = off)
 * @param workerEnabled whether this instance polls for jobs (tests switch it off and drive the worker)
 */
@ConfigurationProperties("expense.import")
public record ImportProperties(
        @DefaultValue("1000") int partLines,
        @DefaultValue("60s") Duration staleAfter,
        @DefaultValue("3") int maxAttempts,
        @DefaultValue("0ms") Duration partDelay,
        @DefaultValue("true") boolean workerEnabled) {}
