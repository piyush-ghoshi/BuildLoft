# Password blocklist: selection record

Identity Task 4, subtask 3 (FR-ID-022, FR-ID-023). Written 2026-12-19, **before** any list was bundled, as the requirement demands.

**Outcome: no list is bundled.** No candidate passed all three conditions (a licence that covers the content and permits redistribution in this public repository, maintained availability from the primary source, and content fit to publish). Following FR-ID-023, the implementation stopped here and the choice went to the founder (options at the end). The loader exists and is tested; with no list, the generated and context candidates still apply.

**Current decision (DEC-028, founder 2026-12-19): Option A, temporarily.** Generated predictable-password checks, exact-match context checks, normalization and the configurable loader; no dataset is bundled whose licensing, provenance or privacy implications are uncertain. Option D (a list supplied by the deployment, outside Git) is the preferred future direction, still subject to verified usage rights. No external password-checking service is used without separate approval. This protection is not comprehensive breached-password protection and must not be described as such.

**Release requirement (DEC-028).** Before public registration opens, an approved blocklist solution must exist with documented source, usage rights, provenance, coverage, update policy, integrity verification, memory requirements and failure behavior. Tracked in [mvp-scope.md](../mvp-scope.md) (release gate G1) and [risk-register.md](../risk-register.md) (RISK-033).

## What the list is for

Passwords must be 15 to 128 code points after NFKC (D-03). Most published "common password" lists consist of short entries, which the length rule already refuses. A bundled list is useful only for its entries of 15 to 128 code points, and only for those that the generated rules (repeated units of up to four, keyboard, digit and letter runs) do not already catch.

## Filtering rule (applied by `PasswordBlocklist`)

1. UTF-8, one entry per line; a leading byte order mark is ignored; lines starting with `#` are comments; invalid UTF-8 fails startup.
2. Entries with an ASCII control character or an unpaired surrogate are dropped (they could never be a password).
3. NFKC normalization, then code point count; kept only if 15 to 128.
4. Case folding (`PasswordText.fold`), then stored in a hash set for exact matching only.

Location: `buildloft.identity.password.blocklist` (default `classpath:identity/password-blocklist.txt`, which does not exist yet). An operator can point it at a file (`file:/path/list.txt`) without a code change; a missing resource means an empty list.

## Candidates checked (sources read 2026-12-19)

Coverage was measured with the real loader on copies downloaded to a temporary directory outside the repository (never committed): `PasswordHashBenchmark` in mode `blocklist`, JDK 21, i5-1035G1. "Kept" means entries of 15 to 128 code points after the filter. "Already refused" means kept entries that the generated candidates refuse anyway.

| Candidate | Source checked | Licence evidence | Availability | Coverage (measured) | Verdict |
|---|---|---|---|---|---|
| UK NCSC top 100,000 (`PwnedPasswordsTop100k.txt`, 2019) | NCSC blog "Passwords, passwords everywhere" | The NCSC site licenses its own content under the Open Government Licence v3.0 "except where otherwise stated" ([example statement](https://www.ncsc.gov.uk/section/keep-up-to-date/malware-analysis-reports); [OGL v3](https://www.nationalarchives.gov.uk/doc/open-government-licence/version/3/)). The list itself comes from Have I Been Pwned, made with Troy Hunt (blog text). OGL does not cover third-party material, and no statement for the file itself could be retrieved | **Withdrawn.** The blog URL now answers "Page removed" and points to the National Archives; the file URL `https://www.ncsc.gov.uk/static-assets/documents/PwnedPasswordsTop100k.txt` answers 404; the National Archives copy refused automated retrieval (HTTP 405). Static since 2019. A copy exists in SecLists (`100k-most-used-passwords-NCSC.txt`) | 99,840 lines, **329 kept**, 23 of them already refused by the generated rules; under 0.1 MiB | Fails availability; licence of the file not confirmed from a primary source |
| Have I Been Pwned, Pwned Passwords | [haveibeenpwned.com/Passwords](https://haveibeenpwned.com/Passwords), [API v3 documentation, licence section](https://haveibeenpwned.com/API/v3) | Permissive: the API page says there are no licensing or attribution requirements on the Pwned Passwords API (attribution welcomed). Breach and paste data is CC BY 4.0 | Maintained; offline copies through the Pwned Passwords downloader | **Not measurable.** The data is SHA-1 or NTLM hashes with counts, no plaintext, so the 15 to 128 filter cannot be applied; the full set is far too large to bundle, and downloading it needs a .NET tool (a global install, not authorized) or about one million range requests | Fails the filtering rule and the size budget, not the licence |
| SecLists, `Passwords/Common-Credentials/xato-net-10-million-passwords-1000000.txt` | [SecLists LICENSE](https://github.com/danielmiessler/SecLists/blob/master/LICENSE) (MIT, Daniel Miessler 2018), [README](https://github.com/danielmiessler/SecLists/blob/master/README.md), the file's own README, and the original release by Mark Burnett ([Medium, 2015-02-10](https://medium.com/xato-security/today-i-am-releasing-ten-million-passwords-b6278bbe7495)) | The MIT licence is granted by the repository author, who did not create the content. The original author released the data "to the public domain" but the same post says it is made available only for academic and research purposes. A production blocklist is neither | SecLists is maintained (last push 2026-12-18); the source data is static since 2015 | 1,000,000 lines, **10,898 kept**, 101 already refused; about 0.7 MiB, loaded in 0.2 to 0.4 s | Fails: licence conflict on the content |
| SecLists, `Passwords/Common-Credentials/Pwdb_top-1000000.txt` | [ignis-sec/Pwdb-Public](https://github.com/ignis-sec/Pwdb-Public) repository metadata (MIT) | MIT from the compiler, who also did not create the content (a compilation of breached credentials) | Repository last pushed 2020-07-01 | 1,000,000 lines, **5,328 kept**, 195 already refused; about 0.35 MiB | Fails: content rights not held by the licensor; not maintained |
| Probable-Wordlists (berzerk0) | Repository metadata | CC BY-SA 4.0 from the compiler; breach-derived | Last pushed 2023-10-04 | Not measured | Same content-rights problem; share-alike terms would apply to our filtered file |

Two further observations that matter for any breach-derived list:

- **Personal data.** Sampling the kept entries of the Xato list showed name and surname combinations, dotted name handles and digit strings shaped like phone numbers. Publishing them in a public repository republishes personal data from breaches. The NCSC entries are mostly keyboard and digit patterns, plus a few junk lines (`$hex[...]`, file names).
- **SecLists itself** advises against storing its files on servers.

## Options presented to the founder (decided: A temporarily, D preferred later; DEC-028)

| Option | What it means | Licence and privacy | Value |
|---|---|---|---|
| **A. No bundled list (current temporary decision, DEC-028)** | Generated and context candidates only; the loader stays ready | None | Refuses the predictable patterns; misses long breached passwords that are not patterns |
| B. Bundle the 329 long NCSC entries | One small file with an OGL and Have I Been Pwned attribution | Licence of the file not confirmed from a primary source; mostly patterns, little personal data | Adds about 306 patterns the generated rules miss (for example `1234567887654321`, `111222333444555`) |
| C. Bundle the long entries of a breach-derived list (Xato or Pwdb) | 5,000 to 11,000 entries, under 1 MiB | Content rights unclear; academic-only condition on Xato; contains personal data | Broader coverage of real long passwords |
| D. Operator-supplied list outside Git | `buildloft.identity.password.blocklist=file:...` on the server, never committed | Licence question becomes a deployment question; nothing published | Same as B or C without publishing |
| E. External breached-password check (Pwned Passwords range API) | Would send a 5-character SHA-1 prefix per check | Needs the separate privacy and availability review (FR-ID-023) | Best coverage; adds an external dependency |

Recommendation at the time (adopted for A by DEC-028, with D as the preferred future direction): keep A for now and decide between B, D or E before open registration. B is the only option whose content is mostly non-personal, but its licence should be confirmed with NCSC or Have I Been Pwned before the file is published. Nothing in Task 4 depends on the choice; adding a list later is a data change plus a test.

## Update policy (once a list is chosen)

Review yearly and whenever the chosen source publishes a new version; record the retrieval date, the line count and the kept count here; never bundle a list without updating this record; the attribution required by the licence goes in the file header (`#` lines) and in this document.

## Limitations

- Exact match only (FR-ID-022): a list entry plus one character passes.
- A list of past breaches says nothing about future ones.
- Case folding is an approximation of Unicode full case folding (upper case, then lower case, in the root locale).
