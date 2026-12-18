---
name: passive-recon
display: Public information research
description: Research using only public sources: official sites, public announcements, certificate transparency logs, encyclopedias, news and public databases. Never sends probing requests to the target host, and every lead must keep a clickable source link.
---

# Public information research

This is a **look-only** research process: no scanning, no brute forcing, no login attempts, no crafted attack requests.
It does one thing: turn information scattered across public places into a ledger others can check.

## Entry points

- The user asks you to look into a company, product, person or domain, and the information may be spread across several public sources.
- The user asks "is there a source for this claim" or "help me verify this".
- You have already searched three or four rounds in one investigation and are losing track of which lead came from where.

## Steps

1. **Define the questions**: write what needs answering as three to five answerable questions. Say up front what cannot be answered; do not drift the goal while searching.
2. **Public sources only**, in priority order: official sites and announcements, then government and regulator records, then certificate transparency logs (crt.sh), then mainstream news, then encyclopedias and public databases, then community discussion (leads only, never conclusions).
3. **Log each lead immediately**: add it with `ledger`, which requires a `source` link. Anything without a link, however plausible, does not go in.
4. **Cross-check**: each fact needs at least two sources that **do not copy the same press release**; with only one source, mark it "single source".
5. **Wrap up**: group the ledger by question and mark each "confirmed / single source / doubtful / not found"; write down what was not found too.
6. **Deliver**: ledger path, conclusions, and the sources behind each conclusion.

## Common mistakes

- **Taking a search snippet for the original**: snippets drop qualifiers. Open the original, then log it.
- **Forgetting this is "no packets"**: once you scan ports, try logins or run directory wordlists, you have crossed the line. None of that happens here.
- **Sources that are rewrites**: three sites reposting the same article are still one source.
- **Writing "not found" as "does not exist"**: the first is a research result, the second a conclusion; they are far apart.
- **Ledger entries as essays**: one line each, fact plus source, is enough.

## Done means

- Every ledger entry has a clickable source; `ledger` rejects entries without a link.
- Conclusions are split into "confirmed / single source / doubtful / not found", with no inference mixed into confirmed facts.
- The user can re-check everything by following the ledger.
- No probing request was ever sent to the target host.

## When to stop and hand back to the user

- The topic touches personal privacy (home address, phone, ID numbers, family members): cover public identity and public roles only, and stop there.
- The user wants to know "can we get in" or "is there a vulnerability": that is a higher capability tier that needs written authorization; say plainly it cannot be done here.
- Sources contradict each other and none can be disproven.
- Continuing needs paid databases or internal material.
