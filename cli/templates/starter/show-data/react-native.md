In `index.js`, import `projectedStore`, `useRow` and `useSelection` from `@moksha/react-native`, then add these components.

```jsx
function PageTitle({ client }) {
  const [store, setStore] = useState(null);
  useEffect(() => {
    const page = projectedStore(Promise.resolve(client), {
      query: { context: 'main', feed: 'page', arguments: {}, ownerScope: 'memory',
        projection: ['title', 'body', 'link', 'linkLabel'], cache: 'memory' },
      range: { start: 0, end: 1 },
    }, row => row);
    setStore(page);
    return () => { page.close().catch(() => {}); };
  }, [client]);
  return store && <FirstTitle store={store} />;
}

function FirstTitle({ store }) {
  const id = useSelection(store, snapshot => snapshot.keys[0]);
  return id === undefined ? null : <Title store={store} id={id} />;
}

const Title = ({ store, id }) => <Text style={{ color: useColors().ink }}>{useRow(store, id).title}</Text>;
```

Show it in `Screen` with `{client && <PageTitle client={client} />}`.
