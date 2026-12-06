# LC-P7 pip-licenses gate — staged for Glenn to apply

**Status: staged, not landed.** This file holds the exact CI step LC-P7's
acceptance requires (`pip-licenses --fail-on="GPL;AGPL;UNKNOWN"`). It is a
docs file because `.github/workflows/*` cannot be pushed from this VM — the
token 403s on workflow files. Glenn applies it from his browser/laptop.

## Where it goes

Append the `license-audit` job to `.github/workflows/ci.yml` (after the
`etl-tests` job). Do not modify the existing jobs.

```yaml
  license-audit:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-python@v5
        with:
          python-version: "3.11"
      - run: pip install -r etl/requirements.txt -r etl/requirements-dev.txt
      - run: pip install pip-licenses
      - name: Fail on GPL/AGPL/UNKNOWN Python licenses (LC-P7)
        run: |
          pip-licenses --format=plain-vertical --with-license-file \
            --fail-on="GPL;AGPL;UNKNOWN"
```

Notes on the step as written:

- `--fail-on` takes a semicolon-separated list; `UNKNOWN` is the load-bearing
  entry — it is what catches an unelected tri-license (`pyphen`, LC-M8)
  and any future unclassifiable dependency.
- `--with-license-file` prints the license text location per package, so a
  failure names the package and the file to check. Drop it if the output is
  too noisy; the fail-on behaviour is unchanged.
- This job intentionally installs the pinned ETL set first, so the audit
  runs against exactly what CI builds with — not a floating resolution.

## Land AFTER LC-P9 (the `pyphen` election)

As staged, this gate **fails on the current tree**: `pyphen` 0.19.0 is
tri-licensed (`GPL-2.0-or-later OR LGPL-2.1-or-later OR MPL-1.1`) with no
election recorded, so `pip-licenses` classifies it UNKNOWN. That is the
gate working as designed, not a false positive. Sequence:

1. Glenn answers LC-D2 (elect LGPL-2.1+ or MPL-1.1, or swap the hyphenator).
2. LC-P9 lands the election in `requirements.txt` + `THIRD_PARTY_LICENSES.md`.
3. Apply this job. First green run is the proof the election is recorded.

If Glenn wants the gate sooner, the only honest interim is to land it red
and let it stay red until LC-P9 — do not add a waiver for `pyphen` that
pre-judges the election.

## Relationship to LC-P5 / LV-P1

This is the Python leg of the Pack 9 gate, not the gate itself. LC-P5 /
LV-P1 (syft CycloneDX + Trivy license scan over the whole tree, SHA-pinned)
is the full gate and lands separately, after LC-P1 + LC-P9 + GC-P1 + D3.
This job does not replace it and must not be presented as the Pack 9 gate.
