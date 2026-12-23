//! Names from the retired framework that data and builds in use still carry. Nothing new uses them.
//!
//! A hosted applet's cookies, storage and files belong to its origin and path, so renaming these
//! would erase what the applet saved.

/// The host label before a hosted applet's id in its origin.
pub const ORIGIN_LABEL: &str = "hacklet-";
/// The first path segment of a hosted applet's screens.
pub const SCREENS_PATH: &str = "hacklet";
/// Where the retired command line placed development builds, under the app's files.
pub const IMPORT_DIRECTORY: &str = "hacklet-import";
/// Folders with the kit copies of retired builders, which applets on earlier SDKs still carry.
pub const KIT_FOLDERS: [&str; 3] = ["hacklet", "let", "factory"];
