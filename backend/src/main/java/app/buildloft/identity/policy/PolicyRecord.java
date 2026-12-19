package app.buildloft.identity.policy;

import java.time.Instant;

/** One recorded acceptance, acknowledgement or statement, with the document version it applied to. */
public record PolicyRecord(long accountId, PolicyKind kind, String version, Instant recordedAt) {}
