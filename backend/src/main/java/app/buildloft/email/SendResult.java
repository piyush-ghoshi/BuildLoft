package app.buildloft.email;

/** @param providerMessageId an id for support correlation; never contains personal data */
public record SendResult(String providerMessageId) {}