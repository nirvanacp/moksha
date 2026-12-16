# applets

Applet and servelet repositories you work on are cloned here. Each is its own repository with its own remote and history; Moksha ignores everything in this folder except this file and the reference applet [example.com](example.com).

Clone each repository as `applets/<owner>/<repository>`, from the Moksha root:

```sh
git clone -b develop https://github.com/nirvana-applets/hacker-news.git applets/nirvana-applets/hacker-news
git clone -b develop https://github.com/nirvana-applets/xlet.git applets/nirvana-applets/xlet
git clone -b develop https://github.com/nirvana-applets/instagram.git applets/nirvana-applets/instagram
```

A servelet shared by several applets is cloned into `applets/servelets/`, where `hacklet applet build` looks for servelets from any applet below this folder:

```sh
git clone -b develop https://github.com/nirvana-applets/bookmark-servelet.git applets/servelets
```

Then run `npm run setup` again, which installs the branch name hooks in the new clones, and `npm run workspace -- applets` to list the applets Moksha finds.

A repository holds one applet at its root, or several in folders at any depth up to 6 levels below it; the [publishing guide](../hacklet/factory/applets/guides/publishing.md) describes both layouts. Moksha finds an applet by the `id` in its `applet.json`, so two clones with one applet id fail the build.
