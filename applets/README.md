# applets

Applet and servelet repositories you work on are cloned here. Each is its own repository with its own remote and history. Moksha ignores everything in this folder except this file and the reference applet [example.com](example.com).

Clone each repository as `applets/<owner>/<repository>`, from the Moksha root:

| Repository | Applet id | Clone into |
| --- | --- | --- |
| [nirvana-applets/hacker-news](https://github.com/nirvana-applets/hacker-news) | `hn-bookmarks`, bundled into the APK | `applets/nirvana-applets/hacker-news` |
| [nirvana-applets/xlet](https://github.com/nirvana-applets/xlet) | `x-bookmarks` | `applets/nirvana-applets/xlet` |
| [nirvana-applets/instagram](https://github.com/nirvana-applets/instagram) | `instagram` | `applets/nirvana-applets/instagram` |
| [nirvana-applets/spotify](https://github.com/nirvana-applets/spotify) | `spotify` | `applets/nirvana-applets/spotify` |
| [nirvana-applets/discord](https://github.com/nirvana-applets/discord) | `discord` | `applets/nirvana-applets/discord` |
| [nirvana-applets/bookmark-servelet](https://github.com/nirvana-applets/bookmark-servelet) | none: the shared `bookmarks` servelet | `applets/servelets` |

```sh
git clone -b develop https://github.com/nirvana-applets/hacker-news.git applets/nirvana-applets/hacker-news
git clone -b develop https://github.com/nirvana-applets/bookmark-servelet.git applets/servelets
```

`hacklet applet build` looks for shared servelets in `applets/servelets/`, for any applet below this folder.

After cloning, run `npm run setup` again, which installs the branch name hooks in the new clones, and `npm run workspace -- applets` to list the applets Moksha finds.

A repository holds one applet at its root, or several in folders at any depth up to 6 levels below it; the [publishing guide](../hacklet/factory/applets/guides/publishing.md) describes both layouts. Moksha finds an applet by the `id` in its `applet.json`, so two clones with one applet id fail the build.
