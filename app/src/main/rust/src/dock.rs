//! Dock model classification policy. Reflection and Android object access stay in Java;
//! package and item-kind decisions are centralized here.

use core::ffi::CStr;

pub fn is_lightning_package(value: &[u8]) -> bool {
    const PACKAGE: &[u8] = b"com.threethan.launcher";
    value == PACKAGE
        || value
            .strip_prefix(PACKAGE)
            .is_some_and(|suffix| suffix.first() == Some(&b'.'))
}

pub fn classify_item_kind(value: &[u8]) -> Option<&'static CStr> {
    match value {
        b"APP" => Some(c"APP"),
        b"LIBRARY" => Some(c"LIBRARY"),
        b"NAVIGATION_ITEM" => Some(c"NAVIGATION_ITEM"),
        b"DIVIDER" => Some(c"DIVIDER"),
        _ => None,
    }
}

pub fn should_inspect_class(class_name: &[u8], is_container: bool) -> bool {
    if is_container {
        return false;
    }
    class_name.starts_with(b"X.")
        || class_name.starts_with(b"com.oculus.")
        || class_name.starts_with(b"com.meta.")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn lightning_package_match_is_exact_or_dot_scoped() {
        assert!(is_lightning_package(b"com.threethan.launcher"));
        assert!(is_lightning_package(b"com.threethan.launcher.settings"));
        assert!(!is_lightning_package(b"com.threethan.launcher2"));
        assert!(!is_lightning_package(b"com.other.launcher"));
    }

    #[test]
    fn item_kind_classifier_accepts_only_known_systemux_kinds() {
        assert_eq!(classify_item_kind(b"APP"), Some(c"APP"));
        assert_eq!(classify_item_kind(b"LIBRARY"), Some(c"LIBRARY"));
        assert_eq!(classify_item_kind(b"NAVIGATION_ITEM"), Some(c"NAVIGATION_ITEM"));
        assert_eq!(classify_item_kind(b"DIVIDER"), Some(c"DIVIDER"));
        assert_eq!(classify_item_kind(b"UNKNOWN"), None);
    }

    #[test]
    fn object_graph_scan_excludes_containers_and_non_meta_classes() {
        assert!(should_inspect_class(b"X.0h3.A03", false));
        assert!(should_inspect_class(b"com.oculus.systemux.DockItem", false));
        assert!(should_inspect_class(b"com.meta.shell.Item", false));
        assert!(!should_inspect_class(b"com.oculus.systemux.DockItem", true));
        assert!(!should_inspect_class(b"android.content.Intent", false));
        assert!(!should_inspect_class(b"java.lang.String", false));
    }
}
