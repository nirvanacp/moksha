In `MainActivity.java`, add this at the end of `connect`. It puts the website's title on the line under the headline.

```java
var page = new computer.nirvana.moksha.javasdk.Feed<>("main", "page", Bindings.Row_page::new)
    .field("title").field("body").field("link").field("linkLabel");
client.observe(page, 0, 1, main, rows -> {
    if (!rows.getItems().isEmpty()) credit.setText(rows.getItems().get(0).getValue().field_title);
}, failure -> { });
```
