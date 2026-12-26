"""Run in a worktree rebased onto main: puts the waiting Burmese into its lang/my.json,
only for phrases that branch has (in de.json) and my.json lacks. Says what is still missing."""
import json, os
D = 'shared/src/commonMain/composeResources/files/lang/'
new = json.load(open(os.path.join(os.path.dirname(os.path.abspath(__file__)), 'myanmar-coming.json')))
my, de = json.load(open(D + 'my.json')), json.load(open(D + 'de.json'))
add = {k: new[k] for k in de if k not in my and k in new}
my.update(add)
json.dump(dict(sorted(my.items())), open(D + 'my.json', 'w'), ensure_ascii=False, indent=0)
print('added', len(add), '| still without Burmese:', sorted(set(de) - set(my)), '| no longer in the app:', sorted(set(my) - set(de)))
