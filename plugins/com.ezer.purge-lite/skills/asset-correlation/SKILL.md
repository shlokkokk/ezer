---
name: asset-correlation
display: Lead correlation ledger
description: Organize public leads already collected into a relationship table: which domains, companies, products and people map to each other, timelines, and conflicting records. Sends no requests; only organizes and judges.
---

# Lead correlation ledger

After a dozen leads, the hard part is not searching more but **knowing which leads describe the same thing**.
This process only organizes: it links ledger entries, marks evidence strength and points out contradictions.

## Entry points

- The ledger has a dozen or more entries and the user asks "how are these related" or "what is the overall picture".
- One subject has several names, domains or product lines that look alike but may not be the same.
- Two sources conflict and you need to judge which is more credible.

## Steps

1. **Extract entities**: pull the companies, products, domains, people and dates from the ledger, one row each.
2. **Link only with evidence**: every link must rest on a ledger record (with a link). Links made because "the names look alike" are marked **speculative** and kept out of the facts.
3. **Build timelines**: order each entity's events by date; when the date is unknown write "date unknown" instead of slotting it in the middle.
4. **Mark contradictions**: when two sources disagree, keep both, with their sources and the point of difference; do not reconcile them yourself.
5. **Grade**: `confirmed` (two independent sources) / `single source` / `speculative` (indirect evidence) / `doubtful` (counter-evidence exists).
6. **Wrap up as a table**: one row per entity, one row per relationship, each relationship followed by its sources. Log new conclusion entries with `ledger`.

## Common mistakes

- **Treating co-occurrence as causation**: two domains on the same IP only means "same server", not "same company".
- **Filling gaps with guesses**: when a link in the chain is missing, write that it is missing; do not add a "probably".
- **Ignoring time**: an entity that was renamed or changed owners cannot have records from different periods merged into one.
- **Over-merging**: merging things because the names are similar makes the whole table wrong at the root.
- **Keeping conclusions but not counter-evidence**: counter-evidence is often more informative than supporting evidence.

## Done means

- Every relationship traces back through the ledger to a source.
- Speculation and fact are clearly separated, and it is obvious which items still need evidence.
- Contradictions are written down, not smoothed over.
- After reading, the user can say which items are most worth pursuing.

## When to stop and hand back to the user

- Key nodes rest only on speculation; linking further is storytelling.
- Judging needs internal material (ownership, contracts, staffing): public channels do not reach that far.
- The user wants "how to exploit this relationship" rather than "what this relationship is": that is beyond organizing; say so plainly.
- Personal identity data is involved: stop at public roles and public identity.
