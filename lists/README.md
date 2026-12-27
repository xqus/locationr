# Place lists

Each file here is a list of places that Locationr can show on the map and tick off when you have been there. **Anyone can add one.** The app finds new lists by itself, and people choose which ones they want.

## Add a list

1. [Make a new file](https://github.com/xqus/locationr/new/main/lists/no) in the folder of the country, such as `no/` for Norway. Name it with small letters `a-z`, numbers and hyphens, and end it with `.csv`: `no/bryggerier-i-bergen.csv`. For a new country, write its two letters and a slash first.
2. Copy this and change it:

   ```
   # name: Bryggerier i Bergen
   # description: Breweries in and around Bergen.
   # kind: other
   # country: NO
   # words: brewery, beer, pub, øl
   # source: Visited by me
   # license: CC0-1.0
   name,latitude,longitude
   7 Fjell Bryggeri,60.33291,5.29595
   Hansa Borg Bryggerier,60.29416,5.2598
   ```

3. Propose the change. GitHub checks the file and tells you which line to fix if something is wrong. When it is merged, the list is in the app within a day.

To correct a list, open its file, press the pencil, and propose the change.

## The top of the file

| Line | What it is |
| --- | --- |
| `name` | What the list is called in the app. |
| `description` | One sentence about it. |
| `kind` | The icon: `peak`, `landmark` or `other`. |
| `country` | Two letters, such as `NO`. Leave the line out for a list that covers more than one country. |
| `words` | More words to find the list by, also in other languages. You can leave it out. |
| `source` | Where the places come from. |
| `license` | What others may do with the list. Use `CC0-1.0` if you made it yourself. |

`# start: on` is only for lists that come with the app.

## The places

One line for each. Positions are degrees with a point; in most maps you can press and hold a place to see them. Put a name with a comma in it in quotes: `"Å, Lofoten"`.

These columns can be added after `longitude`, in any order:

- `height`: meters above the sea. Write `~` in front if it is not exact.
- `kind`: for a place with another icon than the rest of the list.
- `within`: how many meters away still counts as a visit, from 25 to 1000. Use it for large places, such as a fortress or a waterfall.

## What counts as a visit

- A **peak** counts when you are within 150 m on foot.
- A **landmark** counts when you walk past within 100 m.
- Any **other** place counts when you stay within 75 m for ten minutes.

The app works this out on the phone, from the whole history, so visits from before you added the list count too.

## Please

- Copy places only from sources that allow it. Google Maps does not.
- List places that people are welcome to visit, and no private homes.
- Keep a list below 5,000 places. Split a longer one, for example by region.
