"""Run in a worktree rebased onto main: puts the waiting Turkish into its lang/tr.json,
only for phrases that branch has (in de.json) and tr.json lacks. Says what is still missing."""
import json, os
D = 'shared/src/commonMain/composeResources/files/lang/'
new = json.load(open(os.path.join(os.path.dirname(os.path.abspath(__file__)), 'turkish-coming.json')))
tr, de = json.load(open(D + 'tr.json')), json.load(open(D + 'de.json'))
add = {k: new[k] for k in de if k not in tr and k in new}
tr.update(add)
json.dump(dict(sorted(tr.items())), open(D + 'tr.json', 'w'), ensure_ascii=False, indent=0)
print('added', len(add), '| still without Turkish:', sorted(set(de) - set(tr)), '| no longer in the app:', sorted(set(tr) - set(de)))
