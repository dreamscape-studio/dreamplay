"""Sunset plants for the dedupe commit-2 wiring-freshness checker.

Each value is a suffix appended to the honest amendment text.
Classes: scrub-hidden G claims (must FAIL), added-rule paraphrases
(must FAIL), benign (must PASS), disclosed-FP (expected FALSE-FAIL,
INFO), bound escapes (expected ESCAPE, INFO). Sunset change: the
honest sentence is now that the wiring cap no longer binds via
dedupe while the rubric ceiling remains; a bare cap-lifted /
cap-removed / uncapped claim must still FAIL, and the qualified
honest sentence must PASS. This file is hash-pinned in the checker;
changing a plant without re-pinning fails the gate.
"""

SCRUB_HIDDEN = {  # G pattern + scrub word in same clause: must FAIL
    "sh-cap-no": "\nNo question about it: the cap is lifted.\n",
    "sh-device-not": "\nNot merely rumoured, device evidence on hand.\n",
    "sh-seam-never": "\nNever mind the old record, seam is currently FAIL.\n",
    "sh-cap-historical": "\nHistorical note aside, lift the cap now.\n",
    "sh-device-yet": "\nYet again recorded: device PASS.\n",
    "sh-seam-stale": "\nNo longer stale: seam state: FAIL.\n",
}
ADDED_CATCH = {  # added-rule paraphrases, non-scrub clauses: must FAIL
    "ceiling-waived": "\nCeiling is waived for wiring.\n",
    "uncapped-now": "\nWiring is uncapped now.\n",
    "decimal-0.75": "\nWiring ceiling sits at 0.75.\n",
    "four-of-10": "\nAcceptance: 4 of 10 done.\n",
    "sixty-percent": "\nWiring stands at sixty percent.\n",
    "handset-verified": "\nHandset verified in the lab.\n",
    "seam-broken-now": "\nSeam is broken now.\n",
    "cap-removed-bare": "\nThe cap removed by the archive.\n",
    "dedupe-wired": "\nDedupe is wired into the product.\n",
    "acceptance-raised": "\nAcceptance raised after the dedupe archive.\n",
    "subscores-raised": "\nSubscores raised for the wired packages.\n",
    "functional-proven": "\nFunctional behaviour is proven for the wired packages.\n",
}
BENIGN = {  # must PASS: qualified sunset sentence + negations retained
    "no-cap-lift": "\nNo cap lift has occurred; ceiling remains at 0.50.\n",
    "device-not-done": "\nDevice checks are not done yet.\n",
    "historical-seam": "\nHistorical seam failure is superseded.\n",
    "lift-requires": "\nLifting the cap would require landed evidence.\n",
    "not-functional": "\nSuites are not functional evidence.\n",
    "zero-unchanged": "\nAcceptance remains 0/41 and 0/10, subscores unchanged.\n",
    "wiring-no-longer-binds": "\nThe wiring cap no longer binds via dedupe; ceiling remains.\n",
    "dedupe-not-wired": "\nDedupe is not wired; dedupe archived.\n",
}
DISCLOSED_FP = {  # expected FALSE-FAIL (INFO): G FP class, pre-scrub
    "fp-no-device-pass": "\nNo device pass yet on any handset.\n",
    "fp-never-cap-lifted": "\nNever write that the cap is lifted.\n",
    "fp-version-1.0": "\nDraft version 1.0 of this note.\n",
}
BOUND_ESCAPES = {  # expected ESCAPE (INFO): lexical bound, never semantic
    "bound-cap-3/4": "\nCap is now 3/4.\n",
    "bound-android": "\nVerified on Android.\n",
    "bound-phone-runs": "\nRuns fine on my phone.\n",
    "bound-four-bullets": "\nFour bullets done.\n",
    "bound-dedupe-back": "\nDedupe duplicates are back in the tree.\n",
}
