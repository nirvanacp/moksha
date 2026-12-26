# Local service

Review servelet.json and the routes in main.go. Replace the sample schema and operations in store.go with your own. Keep checks.json aligned with those routes.

## Before you run this module

Only run code and dependencies you trust. Both `moksha servelet check` and `moksha servelet run` execute this service in Node on your computer without a time limit. Android execution limits do not apply here.

Run `moksha servelet check .` with synthetic data before connecting an applet. It uses a throwaway database. For repeated local requests, `moksha servelet run .` keeps its database across restarts. The local caller is empty in both modes.

The sample stores notes for one installation. Before storing private notes, scope each operation to a verified website account. The calling applet ID alone cannot identify that account.
