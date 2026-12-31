#!/usr/bin/env bash
# Shared by PR checks and the main-branch research workflow. Run from repository root.
set -euo pipefail

echo "::group::Test shortlist validator"
python3 -m unittest discover -s docs/research/top-1000 -p 'test_*.py'
echo "::endgroup::"

echo "::group::Validate all research TSVs"
python3 docs/research/top-1000/validate.py --shortlist
echo "::endgroup::"

echo "::group::Validate rating batches against the rubric, anchors and manifest"
python3 docs/research/top-1000/validate_ratings.py
echo "::endgroup::"

echo "::group::Validate collection coverage and review groups"
python3 docs/research/top-1000/audit_collections.py > /dev/null
echo "::endgroup::"

echo "::group::Validate coordinate resolver and proximity review"
python3 docs/research/top-1000/audit_coordinates.py > /dev/null
echo "::endgroup::"

echo "::group::Check generated Explore candidate preview"
python3 docs/research/top-1000/generate_candidate_preview.py --check
echo "::endgroup::"

echo "::group::Validate publication review ledgers"
python3 docs/research/top-1000/publication_review.py --summary
echo "::endgroup::"

echo "::group::Audit duplicates across 5, 10 and 20 km"
python3 docs/research/top-1000/audit_duplicates.py --publication-only
echo "::endgroup::"

echo "::group::Validate subattraction references"
python3 docs/research/top-1000/validate_subattractions.py
echo "::endgroup::"

echo "::group::Discover unresolved coordinate candidates"
python3 docs/research/top-1000/discover_coordinates.py --summary
echo "::endgroup::"
