# The debug log

Fructus records what it does, so that errors can be found: starting, opening, saving and sharing, how long that took,
failures, and how an earlier run ended. The log is on from the start. It stays on your phone: Fructus has no network
access and sends nothing by itself.

It takes at most 10 MB and keeps nothing longer than 14 days. It holds no photo and, while **Hide private data** is
on, no error messages, file names or folders.

## Send it with a problem report

1. In the editor, tap the gear and scroll to the end of **Settings**.
2. Tap **Save debug log** or **Share debug log**.
3. Read the file before you attach it to a
   [report](https://github.com/Weegee/fructus/issues/new/choose): reports are public.

## Turn it off or delete it

- **Debug log** off stops all writing. What is already written stays.
- **Delete debug log** removes what was recorded.
- **Hide private data** off writes error messages as they are; they may name files or apps. Turning it on again
  deletes the log. Passwords and keys are removed either way.

A copy made for sharing is removed when you delete the log, and otherwise a day later at the next start.
