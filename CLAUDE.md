# Claude instructions

## Live server API key (Calagopus panel)
- The API key for the live servers (fem-smp, fem-hub, Fem-proxy) is in `C:\Users\leero\Documents\GitHub\FemCore\Calagopus`
  (git-ignored). **Never read, cat, print or log it**, and never put it in a commit, doc or message.
- Use it only through a shell variable so it never reaches your context, e.g. `K=$(tr -d '\r\n' < .../FemCore/Calagopus)`
  inside a script. Better: use the helper scripts in `C:\Users\leero\Documents\Fem-live\calagopus\` (they read the key
  themselves); `C:\Users\leero\Documents\Fem-live\README.txt` has the panel address, server ids and what each script does.
- Read-only checks are fine. Anything that changes the live servers (uploads, config writes, console commands) only when
  Leeroy asks. Never restart them: Leeroy plans restarts with the team.
