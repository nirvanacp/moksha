# Generate an Android project and a local service

Run [setup](../CONTRIBUTING.md#set-up-the-workspace) first. From the repository root, generate a project for each UI toolkit. The examples use the [same page adapter](../cli/moksha/templates/native/page.ts) and a local button. They make no account changes.

```sh
export MOKSHA_HOME="$PWD"
out=$(mktemp -d)
for stack in kotlin java react-native flutter; do
  node cli/moksha/bin/moksha.mjs applet create "$out/$stack" --target "$stack" --mode embedded
  node cli/moksha/bin/moksha.mjs applet check "$out/$stack"
done
node cli/moksha/bin/moksha.mjs applet build "$out/kotlin"
node cli/moksha/bin/moksha.mjs servelet create "$out/notes"
node cli/moksha/bin/moksha.mjs servelet check "$out/notes"
```

Replace kotlin in the build command to try another stack. Open the generated project to edit the screen. The [Go example](../cli/moksha/templates/servelets/go-default/) runs separately with disposable storage. These commands do not install an app.
