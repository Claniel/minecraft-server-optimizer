# Security policy

## Supported versions

Only the latest release gets fixes.

## Reporting a problem

The plugin writes server config files, so these count as security problems:

- a way to make `/advisor apply` or `/advisor rollback` write outside the server folder, follow a symlink, or touch a file that is not on its list of server config files,
- a way to run apply or rollback without the permission or without `/advisor confirm`,
- a way to make `/advisor update-data` load data over plain HTTP or from an unexpected place,
- a report that leaks secrets from the start command or the configs (passwords, tokens, the Velocity secret).

Please do not open a public issue for these. Use GitHub's private reporting: the **Security** tab of this repository, then **Report a vulnerability**. You will get an answer within a week.
