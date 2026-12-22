# SDK contract 1

The following operations are defined for kotlin, java, react-native, flutter, react-web, web. A binding must advertise support before use. An operation can require an additional grant.

| Operation | Request | Reply | Capability |
| --- | --- | --- | --- |
| open | Open | Ready | Session |
| observe | Observe | Subscription | Session |
| setVisibleRange | VisibleRange | Empty | Session |
| refresh | Subscription | Revision | Session |
| acknowledge | DeliveryAck | Empty | Session |
| unsubscribe | Subscription | Empty | Session |
| perform | Perform | Receipt | Session |
| cancel | Attempt | Receipt | Session |
| lookup | Lookup | LookupResult | Session |
| navigate | Navigate | Route | Session |
| back | Empty | Handled | Session |
| showWebsite | Website | Handled | Session |
| service | Service | Value | services |
| storageGet | Storage | Stored | storage |
| storagePut | Write | Revision | storage |
| pickFiles | FilePicker | FileList | files |
| releaseFile | FileRequest | Empty | files |
| media | Media | File | media |
| permission | Permission | Handled | permissions |
| notify | Notification | Handled | notifications |
| share | Share | Handled | share |
| haptic | Haptic | Empty | haptics |
| appearance | Appearance | Empty | appearance |
| openExternal | External | Handled | external |
| diagnostic | Diagnostic | Empty | diagnostics |
| close | Empty | Empty | Session |
