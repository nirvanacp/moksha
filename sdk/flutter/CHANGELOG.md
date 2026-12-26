## 0.12.0

- Use `MokshaSession.openPath` to navigate within the current document. It returns true once the site confirms the account at the destination. If it returns false, check that the destination is still wanted before calling `loadPath`.

## 0.11.0

- Match the version of the other Moksha SDKs. The Flutter API is unchanged.

## 0.10.0

- Match the version of the other Moksha SDKs. The Flutter API is unchanged.

## 0.9.0

- **Breaking:** lower the applet and show the website above it once it has painted. `showWebsite` takes a `WebsiteSheet` and now completes when the page is visible instead of at once. It returns false if the person cancels or the page fails.
- Open outside links with `openLink` in a separate browser page.

## 0.8.0

- Provide Android applet sessions, typed feeds, action receipts and attachment events for Standalone and Lite.
