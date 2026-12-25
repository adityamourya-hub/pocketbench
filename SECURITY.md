# Security

Please report vulnerabilities privately through
[GitHub's security advisories](https://github.com/adityamourya-hub/pocketbench/security/advisories/new),
not in a public issue. Only the latest release is supported.

Worth knowing when you look:

- The app's main activity is exported, as every launcher activity is. Only **debug** builds accept run
  requests by intent, and they check every name before using it in a file path.
- Debug builds let anyone with adb access read the app's files. Use a release build where that matters.
- The Python tool checks every value that it passes to the phone's shell, and escapes everything from a
  session file that it writes into a report.
