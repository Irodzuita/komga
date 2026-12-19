# Local Komga taste export

Use a separate Python runner with the existing Taste Review training/requirements.lock installed. The deployed review web image alone does not include joblib or scikit-learn. The disposable runner built for the smoke test used that web image as a base, installed the lock during image build, and ran inference with no network. Run with the intended Unix UID/GID so the generated private snapshot can be shared with the Komga process without making it public. The exporter reads a trusted local model artifact (joblib is not safe for untrusted files), the Komga SQLite catalog, and the separate Taste Review ratings database. It reads book IDs, tags, and page counts; it doesn't open archives or pictures, contact any service, or write to either database. Specify the intended Komga library UUID explicitly. Only grant the Komga process access to a private output directory; do not serve or commit the generated JSON. Configure Komga's authenticated owner UUID separately. If using Docker, bind-mount the parent directory read-only (not the individual JSON file, since export replaces the file atomically).

Example from the deployed Taste Review project directory, with the helper available as export_taste.py:

    python /path/to/export_taste.py \
      --catalog /path/to/komga/config/database.sqlite \
      --preferences "$PWD/taste-data/labels.sqlite" \
      --review-root "$PWD" \
      --ranker "$PWD/taste-models/book-ranker.joblib" \
      --library-id YOUR_KOMGA_LIBRARY_UUID \
      --output /path/to/private-directory/taste.json

Repeat --library-id to include a second library. The latest explicit +2/+3 and -2 ratings appear in the two columns; the existing classifier still uses the tag preference snapshot recorded at training time. Decisions use model margins with an abstention band, not validated probabilities, so matchPercent is null. The shelf ranks Good suggestions and uses a gentle short-read preference; very strong long books can still outrank short ones. There's no automatic cleanup or record mutation. To roll back, disable the feature or remove the generated file and keep both original databases.

Synthetic contract test: python -B test_export_taste.py

### Komga settings

In the isolated test container or application instance, configure both properties (no value is enabled by default):

    KOMGA_PRIVATE_TASTE_OWNER_ID=<exact internal Komga user ID>
    KOMGA_PRIVATE_TASTE_SNAPSHOT=/private-taste/taste.json

The owner ID is the authenticated Komga ID returned by /api/v2/users/me; it is not the account email, a proxy identity, or an administrator role. Confirm the account before setting it. Make the parent directory readable to the Komga container user and nobody else who doesn't need it. Do not make the snapshot directory a web root or point the loader at a file untrusted users can write. The API uses the already-authenticated Komga principal plus ordinary book/series restrictions and does not need a second network service.

Check with two authenticated accounts on a disposable instance: the configured owner should see the hint on a scored fixture and the shelf on the All Libraries dashboard. A different account, even an administrator, should see neither, and both API requests should return 404. A fixture in a library the owner cannot access should also return 404 and never appear in shelf counts or content. An unrated/unscoped fixture should not gain a hint. Repeat after a snapshot refresh without restarting. The shelf skips already-completed items. No reader history, tags, download behavior or deletion logic is changed.
