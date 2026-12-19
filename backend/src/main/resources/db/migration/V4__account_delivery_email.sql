-- Task 4 Batch A correction (DEC-027): the address that account email is sent to, kept apart from the lookup key.
-- email_normalized (V3) stays the whole address lowercased and stays the unique, case-insensitive lookup key.
-- email_delivery keeps the local part exactly as accepted at registration, with the domain lowercased (the Task 3
-- AddressValidator.normalize form). No provider-specific change (no dot removal, no plus stripping).
-- Every verification, reset and account message goes to email_delivery, never to the address typed in a later request.
-- Applied migrations are append-only: add V5 for changes, never edit this file or V3.

ALTER TABLE account ADD COLUMN email_delivery text;

-- Rows created before this migration only kept the lowercased form, so that is their delivery address.
UPDATE account SET email_delivery = email_normalized WHERE email_delivery IS NULL;

ALTER TABLE account ALTER COLUMN email_delivery SET NOT NULL;

ALTER TABLE account ADD CONSTRAINT account_email_delivery CHECK (
    length(email_delivery) <= 254
    -- ASCII only, so no non-ASCII character can lowercase to an ASCII one (for example the Kelvin sign to k).
    AND octet_length(email_delivery) = char_length(email_delivery)
    -- The same address as the lookup key apart from letter case.
    AND lower(email_delivery COLLATE "C") = email_normalized
    -- The domain is stored lowercased; only the local part keeps its casing.
    AND substring(email_delivery FROM position('@' IN email_delivery))
        = substring(email_normalized FROM position('@' IN email_normalized)));
