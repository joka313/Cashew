/// True in "Cashew Thử", the separate app built with
/// `--dart-define=CASHEW_TEST_BUILD=true`. It may read the real Cloudflare data
/// but must never overwrite it.
const bool isCashewTestBuild = bool.fromEnvironment("CASHEW_TEST_BUILD");
