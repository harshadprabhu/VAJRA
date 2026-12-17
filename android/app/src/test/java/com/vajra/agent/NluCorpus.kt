package com.vajra.agent

/**
 * How real people talk to Vajra, and what Vajra must understand.
 * Each line: where the phone is ("home" or the app on screen) | what was said | what must happen.
 * "what must happen" is matched against Router.plan(); several checks can be joined with " && ",
 * and a check starting with "!" must NOT appear. Runs in CI (NluTest) and on a computer.
 */
object NluCorpus {

    val CASES = """
# ---------- opening apps ----------
home | open whatsapp | intent:open(explicit_app=true, name=WhatsApp)
home | whatsapp kholo | intent:open(explicit_app=true, name=WhatsApp)
home | WhatsApp kholo na | intent:open(explicit_app=true, name=WhatsApp)
home | hey vajra open youtube | intent:open(explicit_app=true, name=youtube)
home | Vajra, open YouTube. | intent:open(explicit_app=true, name=youtube)
home | can you open instagram please | intent:open(explicit_app=true, name=instagram)
home | open insta | name=Instagram
home | umm open whatsapp | name=WhatsApp
home | bro just open youtube quickly | name=youtube
home | opn whatsapp | name=WhatsApp
home | open whats app | name=WhatsApp
home | open watsapp | name=WhatsApp
home | open you tube | name=YouTube
home | yt kholo | name=YouTube
home | i want to open whatsapp | name=WhatsApp
home | i wanna open spotify | name=spotify
home | let's open chrome | name=chrome
home | take me to whatsapp | intent:open && name=WhatsApp && !navigate
home | go to youtube | intent:open && !navigate
home | switch to instagram | intent:open
home | whatsapp | intent:open(explicit_app=true, name=WhatsApp)
home | youtube | intent:open
home | camera | intent:open && name=Camera
home | gpay | intent:open
home | open marketwolf | intent:open && name=marketwolf
home | open krt app | intent:open(explicit_app=true, name=krt)
home | open the settings app | explicit_app=true && name=Settings
home | open play store | name=Play Store
home | launch spotify | explicit_app=true
home | start camera | intent:open && name=Camera
home | can you please open gallery for me | intent:open && name=gallery
home | show me my photos | name=Gallery
home | open camera folder in gallery | name=gallery && name=camera folder
home | open chrome and go to google.com | name=chrome && intent:url(url=google.com)
home | open amazon.in | intent:url(url=amazon.in)
home | marketwolf | intent:open && name=marketwolf
home | krt | maybe:app?

# ---------- opening things inside an app ----------
Gallery | open camera | intent:open(explicit_app=false, name=Camera)
Gallery | open camera folder | intent:open(explicit_app=false, name=camera folder)
Gallery | show screenshots | intent:open(explicit_app=false
WhatsApp | open andy chat | intent:open(explicit_app=false, name=andy)
WhatsApp | open chat with andy | name=andy && !chat with
WhatsApp | open andy's chat | name=andy
YouTube | open shorts | intent:open(explicit_app=false, name=shorts)
YouTube | open whatsapp | intent:open(explicit_app=true, name=WhatsApp)
YouTube | open library | intent:open(explicit_app=false, name=library)
MarketWolf | open portfolio | intent:open(explicit_app=false, name=portfolio)

# ---------- closing ----------
YouTube | close this | intent:close_app
YouTube | close youtube | intent:close_app(app=youtube)
YouTube | close the app | intent:close_app && !app=
YouTube | exit | intent:close_app
YouTube | kill this app | intent:close_app
YouTube | band karo | intent:close_app
YouTube | youtube band karo | intent:close_app(app=youtube)
Gallery | close gallery | intent:close_app(app=gallery)
home | close all apps | intent:close_all
home | clear recent apps | intent:close_all
home | clear all | intent:close_all
home | close everything | intent:close_all

# ---------- navigation ----------
YouTube | go back | intent:back
YouTube | back | intent:back
YouTube | peeche jao | intent:back
YouTube | go home | intent:home
home | home screen | intent:home
YouTube | scroll down | intent:scroll(direction=down)
YouTube | scroll down a bit | direction=down
YouTube | swipe up | direction=up
YouTube | go to top | direction=up
Gallery | next photo | direction=next
Gallery | previous photo | direction=previous
Gallery | swipe left | direction=next
home | open recent apps | intent:recents
home | open notifications | intent:notifications
home | take a screenshot | intent:screenshot
home | screenshot lo | intent:screenshot
home | lock the phone | intent:lock
YouTube | go back and scroll down | intent:back && intent:scroll(direction=down)

# ---------- torch ----------
home | turn on torch | torch(on=true)
home | torch on | torch(on=true)
home | on torch | torch(on=true)
home | switch on the flashlight | torch(on=true)
home | flashlight on karo | torch(on=true)
home | torch band karo | torch(on=false)
home | turn the torch off | torch(on=false)
home | lights on | torch(on=true)
home | flash light off | torch(on=false)

# ---------- settings toggles ----------
home | turn on wifi | setting(thing=wifi, want=on)
home | wifi on | setting(thing=wifi, want=on)
home | wi fi off | setting(thing=wifi, want=off)
home | wifi chalu karo | setting(thing=wifi, want=on)
home | bluetooth band karo | setting(thing=bluetooth, want=off)
home | switch on bluetooth | setting(thing=bluetooth, want=on)
home | turn bluetooth off | setting(thing=bluetooth, want=off)
home | turn on hotspot | setting(thing=hotspot, want=on)
home | enable dark mode | setting(thing=dark mode, want=on)
home | turn on airplane mode | setting(thing=airplane mode, want=on)
home | turn on location | setting(thing=location, want=on)
home | open wifi settings | setting(thing=wifi, want=)
home | open settings | settings_home
home | settings | settings_home
home | restart phone | power_menu
home | switch off my phone | power_menu

# ---------- brightness ----------
home | increase brightness | brightness(step=up)
home | brightness up | brightness(step=up)
home | make the screen brighter | brightness(step=up)
home | reduce brightness | brightness(step=down)
home | brightness kam karo | brightness(step=down)
home | set brightness to 50 | brightness(pct=50)
home | brightness 30% | brightness(pct=30)
home | full brightness | brightness(pct=100)

# ---------- volume and sound ----------
home | volume up | volume_up
home | increase the volume | volume_up
home | make it louder | volume_up
home | louder | volume_up
home | awaaz badhao | volume_up
home | volume down | volume_down
home | lower the volume | volume_down
home | reduce volume | volume_down
home | too loud | volume_down
home | volume 50 | volume_set(pct=50)
home | set volume to 30 percent | volume_set(pct=30)
home | full volume | volume_max
home | mute | mute
home | silent mode | ringer(mode=silent)
home | put phone on vibrate | ringer(mode=vibrate)
home | silent mode on karo | ringer(mode=silent) || setting

# ---------- time, date, battery, maths ----------
home | what time is it | everyday:time
home | whats the time | everyday:time
home | ok vajra whats the time | everyday:time
home | time kya hua | everyday:time
home | kitne baje hai | everyday:time
home | can you tell me the time | everyday:time
home | time | everyday:time
home | what's the date today | everyday:date
home | aaj ki date kya hai | everyday:date
home | battery | everyday:battery
home | how much battery is left | everyday:battery
home | battery kitni hai | everyday:battery
home | what is 15% of 2340 | calc(value=351)
home | 234 times 12 | calc(value=2,808)
home | what's 25 plus 17 | calc(value=42)
home | whats 2+2 | calc(value=4)
home | what is 100 divided by 4 | calc(value=25)
home | how much is 12 x 12 | calc(value=144)

# ---------- alarms, timers, reminders ----------
home | set an alarm for 7 am | alarm(hour=7, minute=0
home | wake me up at 6:30 | alarm(hour=6, minute=30
home | wake me at 7 | alarm(hour=7, minute=0
home | set alarm 6 am | alarm(hour=6, minute=0
home | alarm for 7 in the morning | alarm(hour=7, minute=0
home | 7 baje ka alarm lagao | everyday:alarm
home | 6 baje utha dena | alarm(hour=6, minute=0
home | set alarm for 9 pm | alarm(hour=21, minute=0
home | set an alarm | everyday:ask
home | cancel my alarm | alarms_show(cancel=true)
home | show my alarms | everyday:alarms_show
home | set a timer for 10 minutes | timer(seconds=600
home | 10 minute timer | timer(seconds=600
home | timer for 5 mins | timer(seconds=300
home | set timer 30 sec | timer(seconds=30
home | one hour timer | timer(seconds=3600
home | half an hour timer | timer(seconds=1800
home | remind me in 20 minutes to check the oven | timer(seconds=1200, label=check the oven)
home | remind me in 1 hour to drink water | timer(seconds=3600, label=drink water)
home | remind me to drink water in 30 minutes | timer(seconds=1800, label=drink water)
home | remind me at 6 pm to call mom | alarm(hour=18, minute=0, label=call mom)
home | remind me to call mom at 6 pm | alarm(hour=18, minute=0, label=call mom)
home | remind me tomorrow to pay rent | calendar_add(title=Reminder: pay rent
home | remind me to pay rent tomorrow at 9 am | calendar_add(title=Reminder: pay rent
home | remind me to drink water | everyday:ask
home | remind andy to bring the charger | skill:message(name=andy

# ---------- calls ----------
home | call mom | call(who=mom, video=false, whatsapp=false)
home | mummy ko call karo | call(who=mummy
home | call papa | call(who=papa
home | call 9820012345 | call(who=9820012345
home | call mom on speaker | call(who=mom,
home | ring andy | call(who=andy
home | call andy on whatsapp | call(who=andy, video=false, whatsapp=true)
home | whatsapp call andy | call(who=andy, video=false, whatsapp=true)
home | video call andy | call(who=andy, video=true, whatsapp=true)
home | andy ko video call karo | call(who=andy, video=true
home | give mom a call | call(who=mom
WhatsApp | call him | inapp:tap && call
WhatsApp | video call her | inapp:tap && video call

# ---------- messages ----------
home | message andy on whatsapp if he is up for dinner at 8 pm | message(name=andy, channel=whatsapp, what=if he is up for dinner at 8 pm)
home | whatsapp andy that i will be late | message(name=andy, channel=whatsapp, what=i will be late)
home | tell mom i'm on my way | message(name=mom, channel=whatsapp, what=i'm on my way
home | text riya saying call me | message(name=riya
home | send a message to harshad prabhu about the meeting | message(name=harshad prabhu
home | andy ko message karo ki dinner pe chal | message(name=andy, channel=whatsapp, what=dinner pe chal
home | send hi to andy | message(name=andy, channel=whatsapp, what=hi)
home | say good night to mom | message(name=mom, channel=whatsapp, what=good night)
home | send andy a message saying hi | message(name=andy, channel=whatsapp, what=hi)
home | reply to andy ok | message(name=andy, channel=whatsapp, what=ok)
home | message mom | message(name=mom
home | text andy | message(name=andy
home | message mom hi | message(name=mom, channel=whatsapp, what=hi
home | ask andy if he is free | message(name=andy, channel=whatsapp, what=if he is free)
home | tell riya to call me | message(name=riya
home | ping andy on whatsapp | message(name=andy
home | send whatsapp to andy hello | message(name=andy, channel=whatsapp, what=hello
home | sms mom that i reached | message(name=mom, channel=sms
home | message harshad prabhu | message(name=harshad && name2=harshad prabhu
home | send my last photo to andy | share_photo(who=andy && !skill:message
home | share my latest screenshot with riya | share_photo(who=riya, screenshot=true)
home | open whatsapp and message andy hi | intent:open && skill:message(name=andy

# ---------- messaging inside a chat ----------
WhatsApp | send hi | inapp:type_send(text=hi)
WhatsApp | reply ok | inapp:type_send(text=ok)
WhatsApp | type hi and send | inapp:type_send(text=hi)
WhatsApp | type hello | inapp:type(text=hello
WhatsApp | search andy | inapp:app_search(q=andy)

# ---------- music and video ----------
home | play arijit singh | play_media(what=arijit singh, where=youtube)
home | play shape of you on spotify | play_media(what=shape of you, where=spotify)
home | play lofi on youtube | play_media(what=lofi, where=youtube)
home | play some music | media_key(key=play)
home | play music | media_key(key=play)
home | gaana bajao | media_key(key=play)
home | play kesariya on jiosaavn | open_and_play(app=jiosaavn, q=kesariya)
home | youtube pe lofi bajao | play_media(what=lofi, where=youtube)
home | pause | media_key(key=pause)
home | pause the music | media_key(key=pause)
home | gaana band karo | media_key(key=pause)
home | resume | media_key(key=play)
home | next song | media_key(key=next)
home | skip | media_key(key=next)
home | previous song | media_key(key=previous)
home | play 2048 on chrome | !play_media
home | play chess online | !play_media
YouTube | play any video | inapp:play_first
YouTube | play the first video | inapp:play_first || inapp:play_nth(n=0)
YouTube | play a video | inapp:play_first
YouTube | play something | inapp:play_first
YouTube | play the second video | inapp:play_nth(n=1)
YouTube | open the third result | inapp:play_nth(n=2)
YouTube | play arijit singh | inapp:play_search(q=arijit singh)
YouTube | search for lofi music | inapp:app_search(q=lofi music)
YouTube | search lofi | inapp:app_search(q=lofi)
YouTube | like this video | inapp:tap && like
YouTube | like the video | inapp:tap && like
YouTube | subscribe | inapp:tap && subscribe
YouTube | skip ad | inapp:tap && skip ad
YouTube | skip the ad | inapp:tap && skip ad
YouTube | full screen | inapp:tap && full screen
YouTube | share this video | inapp:tap && share
YouTube | next video | media_key(key=next)
YouTube | pause the video | media_key(key=pause)
YouTube | tap on subscribe | inapp:tap(names=subscribe
home | open youtube and play any video | intent:open && inapp:play_first
home | open youtube and search for lofi | intent:open && inapp:app_search(q=lofi)
home | open spotify and play arijit singh | intent:open && inapp:play_search(q=arijit singh)

# ---------- logging in and forms ----------
MarketWolf | login | inapp:login
MarketWolf | log in | inapp:login
MarketWolf | tap login | inapp:tap && login
MarketWolf | click on login button | inapp:tap && login
MarketWolf | enter my email harshad@gmail.com | inapp:fill(field=email, hint=e-?mail, value=harshad@gmail.com)
MarketWolf | enter my mobile number 9820012345 | inapp:fill(field=mobile number
MarketWolf | my number is 9820012345 | inapp:fill(field=number
MarketWolf | my email is harshad@gmail.com | inapp:fill(field=email
MarketWolf | type my password | inapp:secret_field(code=false)
MarketWolf | enter password | inapp:secret_field(code=false)
MarketWolf | enter the otp | inapp:secret_field(code=true)
MarketWolf | continue | inapp:button && continue
MarketWolf | tap continue | inapp:tap && continue
MarketWolf | press next | inapp:tap && next
MarketWolf | submit | inapp:button && submit
MarketWolf | get otp | inapp:button && get otp
MarketWolf | accept | inapp:button && accept
MarketWolf | skip | inapp:button && skip
MarketWolf | ok | inapp:button && ok
MarketWolf | yes | inapp:button && yes
MarketWolf | no | inapp:button && no
MarketWolf | cancel | inapp:button && cancel
MarketWolf | not now | inapp:button && not now
MarketWolf | search reliance | inapp:app_search(q=reliance)
MarketWolf | add to watchlist | maybe:app?/button?add to watchlist
MarketWolf | buy reliance | model:

# ---------- camera ----------
home | take a photo | camera(mode=photo)
home | click a pic | camera(mode=photo)
home | take a picture | camera(mode=photo)
home | photo khicho | camera(mode=photo)
home | take a selfie | camera(mode=selfie)
home | selfie lo | camera(mode=selfie)
home | record a video | camera(mode=video)
home | scan qr code | camera(mode=qr)
home | open camera and take a photo | intent:open && camera(mode=photo)
Camera | take photo | camera(mode=photo)
Camera | click | inapp:shutter(video=false)
Camera | capture | inapp:shutter(video=false)
Camera | stop recording | inapp:shutter(video=true)
Camera | switch camera | inapp:tap && switch camera
Camera | front camera | inapp:tap && switch camera
Gallery | open the first photo | inapp:play_nth(n=0)
Gallery | share this | inapp:tap && share

# ---------- maps ----------
home | navigate to office | navigate(place=office)
home | take me home | navigate(place=home)
home | directions to andheri station | navigate(place=andheri station)
home | go to office | navigate(place=office)
home | petrol pump near me | nearby(what=petrol pump)
home | find the nearest atm | nearby(what=atm)
home | where am i | where_am_i
home | how far is pune | route(place=pune)

# ---------- searching ----------
home | search for iphone 16 on amazon | site_search(site=amazon, q=iphone 16)
home | search biryani on zomato | open_and_search(app=zomato, q=biryani)
home | search reliance in marketwolf | open_and_search(app=marketwolf, q=reliance)
home | search for lofi on youtube | site_search(site=youtube, q=lofi)
home | youtube pe lofi search karo | site_search(site=youtube, q=lofi)
home | google who is the pm of india | web_search(q=who is the pm of india)
home | search for weather in mumbai | app_or_web_search(app=mumbai, q=weather, full=weather in mumbai)
home | what's the weather | everyday:weather
home | will it rain today | everyday:weather
home | install swiggy app | install(q=swiggy)
home | install swiggy | install(q=swiggy)
home | download zomato | install(q=zomato)
home | download this file | !install
home | translate good morning to hindi | translate_text(text=good morning, lang=hindi)

# ---------- questions ----------
home | who is the prime minister of india | question
home | what does emi mean | question
home | how many grams in a cup | question

# ---------- lists, notes, notifications, screen ----------
home | add milk and eggs to shopping list | list_add(list=shopping, items=milk|eggs)
home | add bread to my grocery list | list_add(list=grocery, items=bread)
home | what's on my shopping list | list_show(list=shopping)
home | note that the wifi password is on the fridge | note_add(text=the wifi password is on the fridge)
home | read my notes | notes_show
home | add a note buy milk | note_add(text=buy milk
home | open the clock app and add a new alarm for 7:15 am called gym | alarm(hour=7, minute=15, label=gym
home | set an alarm for 6 am named workout | label=workout
home | find the android version | phone_info(what=android
home | open messages and start a new conversation | !name=a new
com.android.chrome | search youtube for lofi music | open_and_search(app=youtube
home | what android version is this phone on | phone_info(what=android
home | what is the model name of this phone | phone_info(what=model
home | how much storage is free on this phone | phone_info(what=storage
home | um open the settings app | settings
home | time kya hua hai | everyday:time
home | kitne baje hain | everyday:time
home | search youtube for lofi music | open_and_search(app=youtube && lofi music
home | open settings and turn on dark theme | setting(thing=dark mode, want=on
home | turn on dark mode | setting(thing=dark mode, want=on
com.android.chrome | open a new tab | new_tab
home | open chrome and open a new tab | new_tab
home | open the clock app and start the stopwatch | stopwatch
com.google.android.deskclock | start the stopwatch | stopwatch
home | create a note that the meeting is at 5 | note_add(text=the meeting is at 5
com.android.settings | tap on network and internet | network and internet
com.android.settings | click on terms and conditions | terms and conditions
com.android.settings | open settings and turn on dark theme | settings && dark
home | read my notifications | everyday:notifications
home | any new messages | everyday:notifications
home | what did andy say | notifications(who=andy)
home | read this | screen(mode=read)
home | summarise this page | screen(mode=summarise)
home | what's on my screen | screen(mode=summarise)
home | summarise the whole chat | screen(mode=whole && dir=up && q=Summarise this chat
com.whatsapp | summarize this entire conversation | screen(mode=whole && dir=up
home | summarise the whole page | screen(mode=whole && dir=down
com.android.chrome | read the whole article and tell me the main points | screen(mode=whole && q=Tell me the main points
com.whatsapp | go through the whole group chat and tell me what rahul said about the party | screen(mode=whole && dir=up && rahul
home | turn on swarm mode | swarm(on=true
home | swarm mode off | swarm(on=false
home | use swarm | swarm(on=true
home | disable swarm | swarm(on=false
home | what is this | skill:lens
home | google lens this | skill:lens
home | make a digital copy of this diagram | skill:diagram

# ---------- calendar and email ----------
home | what's on my calendar today | calendar_read(day=today)
home | do i have any meetings tomorrow | calendar_read(day=tomorrow)
home | add a meeting with andy tomorrow at 5 pm | calendar_add(title=Meeting with andy)
home | email riya about the report | email(who=riya, topic=the report)

# ---------- second round (found by blind testing) ----------
home | yo vajra open up whatsapp | intent:open(explicit_app=true, name=WhatsApp)
home | whatsapp open kar | intent:open && name=WhatsApp && !message
home | youtube open please | intent:open && name=youtube
home | check my email | name=Gmail
home | check my mails | name=Gmail
home | play some old hindi songs | play_media(what=old hindi
home | play the next one | media_key(key=next)
home | play next | media_key(key=next)
home | volume full | volume_max
home | increase volume to max | volume_max
home | screen brightness low | brightness(step=down)
home | how much charge is left | everyday:battery
home | is my phone charging | everyday:battery
home | wake me up in 30 minutes | timer(seconds=1800
home | alarm in 10 minutes | timer(seconds=600
home | stop the timer | timers_show
home | call my wife | call(who=wife
home | call mom on whatsapp video | call(who=mom, video=true, whatsapp=true)
home | wish riya happy birthday | message(name=riya, channel=whatsapp, what=happy birthday
home | read whatsapp messages | notifications(app=whatsapp)
home | clear notifications | intent:clear_notifications
home | how to go to bandra | navigate(place=bandra)
home | nearest petrol pump | nearby(what=petrol pump)
home | how's the weather | everyday:weather
home | take screenshot and send to andy | intent:screenshot && share_photo(who=andy, screenshot=true)
home | take a photo and send it to mom | camera(mode=photo) && share_photo(who=mom, screenshot=false)
home | screenshot | intent:screenshot
home | turn off screen | intent:lock
home | go back twice | intent:back  ||  intent:back
home | go to home screen | intent:home && !navigate
home | set alarm for 7 and turn on silent mode | everyday:alarm && ringer(mode=silent)
home | message andy hi and call mom | message(name=andy && call(who=mom
home | tell andy to buy milk and eggs | message(name=andy, channel=whatsapp, what=buy milk and eggs)
home | turn on wifi and open youtube | setting(thing=wifi, want=on) && intent:open
home | open settings and turn on bluetooth | settings_home && setting(thing=bluetooth, want=on)
home | open camera and take a selfie | intent:open && camera(mode=selfie)
WhatsApp | call mom | call(who=mom, video=false, whatsapp=true)
home | open whatsapp and call mom | intent:open && call(who=mom, video=false, whatsapp=true)

# ---------- third round: inside shopping / social / browser apps ----------
YouTube | play the video | inapp:play_first
Spotify | play the video | inapp:play_first
YouTube | pause it | media_key(key=pause)
YouTube | mute it | everyday:mute
YouTube | like it | inapp:tap && like
Instagram | follow him | inapp:tap && follow
Instagram | next reel | direction=next
Instagram | open reels | intent:open(explicit_app=false, name=reels)
Chrome | close this tab | inapp:tap && close tab && !close_app
Chrome | refresh | inapp:tap && refresh
Chrome | reload the page | inapp:tap && refresh
Chrome | go to amazon.in | intent:url(url=amazon.in)
Chrome | copy the link | button?copy the link
Amazon | search red shoes under 1000 | inapp:app_search(q=red shoes under 1000)
Amazon | add to cart | button?add to cart
Amazon | buy now | model: buy now && !button?
Amazon | show my orders | intent:open(explicit_app=false, name=orders)
YouTube | go to settings | intent:open(explicit_app=false, name=Settings)
YouTube | scroll down and play the third video | intent:scroll(direction=down) && inapp:play_nth(n=2)

# ---------- typing anywhere, browser picker ----------
home | type hello | inapp:type(text=hello
home | type pizza near me and search | inapp:type(text=pizza near me, box=, enter=true)
WhatsApp | type good morning | inapp:type(text=good morning
Chrome | write iphone price in the search box | inapp:type(text=iphone price, box=search
YouTube | lofi music likho | inapp:type(text=lofi music
Open with | chrome | inapp:pick_app(name=chrome)
Open with | open with chrome | inapp:pick_app(name=chrome)
home | search for cheap flights on chrome | site_search(site=google, q=cheap flights, browser=chrome)
home | search cricket score | web_search(q=cricket score)

# ---------- speech slips seen on the phone ----------
WhatsApp | typhoid | inapp:type(text=hi
WhatsApp | typed hello there | inapp:type(text=hello there
WhatsApp | send hello bro | inapp:type_send(text=hello bro
YouTube | play the video | inapp:play_first

# ---------- notes and drawing sessions ----------
home | take notes | session:notes_start
home | start taking notes | session:notes_start
home | new note | session:notes_start
home | take a list of groceries | session:notes_start(title=groceries, list=true)
home | make a shopping list | session:notes_start(title=shopping, list=true)
home | note down a list of things to pack | session:notes_start(title=things to pack, list=true)
home | take a note that the wifi password is on the fridge | note_add || session && !list=true
home | note that the wifi password is on the fridge | note_add(text=the wifi password is on the fridge)
home | add milk to my shopping list | list_add(list=shopping, items=milk)
home | what's on my shopping list | list_show(list=shopping)
home | google excel draw | intent:open && excalidraw
home | open excel draw | intent:open(explicit_app=true, name=excalidraw)
home | start creating a block diagram | session:draw_start(kind=block, about=)
home | draw a flowchart of user to login to dashboard | session:draw_start(kind=flow, about=user to login to dashboard)
home | create a diagram showing customer, order, payment and delivery | session:draw_start && about=customer, order, payment and delivery
home | make a block diagram of an online shopping system | session:draw_start(kind=block, about=an online shopping system)
home | draw a diagram in excalidraw | session:draw_start
home | make a digital copy of this diagram | skill:diagram

# ---------- tapping anywhere, sketches ----------
home | click on cancel | inapp:tap && cancel
home | tap ok | inapp:tap && ok
home | draw a sheep | session:sketch(what=sheep)
home | draw me a cute cat | session:sketch(what=cute cat)
home | sketch a house | session:sketch(what=house)
home | draw a box | !session:sketch
home | draw a diagram | session:draw_start

# ---------- steps the planner writes: all must run instantly ----------
home | open youtube | intent:open
YouTube | tap search | inapp:tap && search
YouTube | type lofi and search | inapp:type(text=lofi, box=, enter=true)
YouTube | play the first video | inapp:play_first || play_nth(n=0)
WhatsApp | tap andy | inapp:tap && andy
WhatsApp | type hello | inapp:type(text=hello
Chrome | scroll down | intent:scroll(direction=down)
Chrome | go back | intent:back
Settings | tap wi-fi | inapp:tap && wi-fi
""".trimIndent()

    data class Case(val where: String, val said: String, val expect: String)

    val cases: List<Case> = CASES.lines()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("#") }
        .map { line ->
            val p = line.split(" | ", limit = 3)
            require(p.size == 3) { "Bad corpus line: $line" }
            Case(p[0].trim(), p[1].trim(), p[2].trim())
        }

    /** Boxes Vajra must read from spoken diagram descriptions. */
    val CHAINS = mapOf(
        "user to login to dashboard" to listOf("User", "Login", "Dashboard"),
        "customer, order, payment and delivery" to listOf("Customer", "Order", "Payment", "Delivery"),
        "A -> B -> C" to listOf("A", "B", "C"),
        "browser then web server then database" to listOf("Browser", "Web server", "Database"),
    )

    /** The planner's streamed text must become clean steps, whatever pieces it arrives in. */
    fun planTextChecks(): List<String> {
        val out = ArrayList<String>()
        val sp = PlanText.Splitter()
        val lines = ArrayList<String>()
        for (piece in listOf("1. Op", "en YouTube\n2) tap **Search**\n- type lofi a", "nd search\nHere is the plan:\n", "done: playing lofi")) lines += sp.feed(piece)
        lines += sp.flush()
        val want = listOf("Open YouTube", "tap Search", "type lofi and search", "done: playing lofi")
        if (lines != want) out.add("[planner] lines: expected $want\n      got:      $lines")
        if (PlanText.kind("done: playing lofi") != PlanText.Line.Done("playing lofi")) out.add("[planner] done line not recognised")
        if (PlanText.kind("ask: which Andy?") != PlanText.Line.Ask("which Andy?")) out.add("[planner] ask line not recognised")
        if (PlanText.kind("wait") != PlanText.Line.Wait) out.add("[planner] wait line not recognised")
        if (PlanText.kind("tap search") != PlanText.Line.Step("tap search")) out.add("[planner] step line not recognised")
        return out
    }

    /** Swarm mode's pure parts: splitting long text, sharing it out, and the planning race. */
    fun swarmChecks(): List<String> {
        val out = ArrayList<String>()
        val text = (1..400).joinToString("\n") { "line $it of a long chat with some words in it" }
        val parts = SwarmText.chunks(text, 5000)
        if (parts.size < 3 || parts.any { it.length > 5000 }) out.add("[swarm] chunks: ${parts.map { it.length }}")
        if (parts.joinToString("\n") != text) out.add("[swarm] chunks lost or changed text")
        if (parts.drop(1).any { !it.startsWith("line ") }) out.add("[swarm] chunks should cut at line ends")
        val shared = SwarmText.assign(parts, listOf("a", "b"))
        if (shared.getValue("a").map { it.first } != parts.indices.filter { it % 2 == 0 }) out.add("[swarm] assign: $shared")
        // Race: b finishes a line first and wins; a's words never reach the plan.
        val got = StringBuilder()
        var won = ""
        val race = SwarmText.Race({ won = it }) { got.append(it) }
        race.feed("a", "Open You")
        race.feed("b", "open ")
        race.feed("b", "youtube\ntap se")
        if (race.feed("a", "Tube\n")) out.add("[swarm] loser should be told to stop")
        race.feed("b", "arch\n")
        if (won != "b" || got.toString() != "open youtube\ntap search\n") out.add("[swarm] race: won=$won got=${got}")
        // Nobody wrote a line break: the first to finish wins.
        val got2 = StringBuilder()
        val r2 = SwarmText.Race { got2.append(it) }
        r2.feed("a", "done: it's 5 pm")
        if (!r2.finished("a") || got2.toString() != "done: it's 5 pm") out.add("[swarm] finish-without-newline")
        // A blank first line doesn't win.
        val r3 = SwarmText.Race { }
        r3.feed("a", "\n")
        if (r3.winner != null) out.add("[swarm] blank line won")
        return out
    }

    /** The home screen's Recent list, read from the log. */
    fun recentChecks(): List<String> {
        val out = ArrayList<String>()
        val log = listOf(
            "Command: open youtube", "Step 1 [instant]: open youtube -> opened YouTube", "Result: Opened YouTube.  (420 ms)",
            "Command: message andy hi   (heard: message andy hi)", "Result: Couldn't find Andy in your contacts.  (1300 ms)",
            "Command: summarise the whole chat",
        )
        val r = RecentText.parse(log)
        if (r.size != 3) out.add("[recent] size ${r.size}")
        else {
            if (r[0] != RecentText.Entry("summarise the whole chat", "", null, null)) out.add("[recent] running: ${r[0]}")
            if (r[1] != RecentText.Entry("message andy hi", "Couldn't find Andy in your contacts.", 1300, false)) out.add("[recent] failed: ${r[1]}")
            if (r[2] != RecentText.Entry("open youtube", "Opened YouTube.", 420, true)) out.add("[recent] ok: ${r[2]}")
        }
        if (RecentText.time(1300) != "1.3 s" || RecentText.time(420) != "420 ms") out.add("[recent] time format")
        return out
    }

    /** The Vajra Agent's command language must parse exactly, however the AI formats it. */
    fun agentChecks(): List<String> {
        val out = ArrayList<String>()
        fun t(line: String, want: AgentText.Cmd) { val got = AgentText.parse(line); if (got != want) out.add("[agent] \"$line\" -> $got (expected $want)") }
        t("tap #12", AgentText.Cmd.Tap(12))
        t("- Tap [7]", AgentText.Cmd.Tap(7))
        t("1. click #3", AgentText.Cmd.Tap(3))
        t("long press #5", AgentText.Cmd.Tap(5, long = true))
        t("tap 540 1200", AgentText.Cmd.TapXY(540, 1000))
        t("tap (120, 880)", AgentText.Cmd.TapXY(120, 880))
        t("type #4 \"hello there\"", AgentText.Cmd.Type(4, "hello there", false))
        t("type #4 \"lofi music\" enter", AgentText.Cmd.Type(4, "lofi music", true))
        t("type \"buy milk\"", AgentText.Cmd.Type(null, "buy milk", false))
        t("type \"weather\" and search", AgentText.Cmd.Type(null, "weather", true))
        t("scroll down", AgentText.Cmd.Scroll("down"))
        t("swipe left", AgentText.Cmd.Scroll("left"))
        t("back", AgentText.Cmd.Key("back"))
        t("go home", AgentText.Cmd.Key("home"))
        t("open WhatsApp", AgentText.Cmd.Open("WhatsApp"))
        t("open the Clock app", AgentText.Cmd.Open("Clock"))
        t("done: Dark theme is on", AgentText.Cmd.Done("Dark theme is on"))
        t("ask: Which Andy?", AgentText.Cmd.Ask("Which Andy?"))
        t("look", AgentText.Cmd.Look)
        t("wait", AgentText.Cmd.Wait)
        t("type #8 \"test user\\n\"", AgentText.Cmd.Type(8, "test user", true))
        t("set #17 max", AgentText.Cmd.Slide(17, "max"))
        t("set #4 to 50%", AgentText.Cmd.Slide(4, "50"))
        val ls = AgentText.Lines(); val got = ls.feed("type #8 \"te") + ls.feed("st\"\ntap #3\n") + ls.flush()
        if (got != listOf("type #8 \"test\"", "tap #3")) out.add("[agent] lines keep quotes: $got")
        if (AgentText.parse("I will now tap the button") !is AgentText.Cmd.Unknown) out.add("[agent] prose must not become an action")
        val labels = AgentText.labels("Active app: x\n[12] Button: Send | Send message (tap) @900,950\n[3] TextView: Display @500,300")
        if (labels != mapOf(12 to "Send | Send message", 3 to "Display")) out.add("[agent] labels: $labels")
        if (!AgentText.changesScreen(AgentText.Cmd.Type(1, "x", true)) || AgentText.changesScreen(AgentText.Cmd.Type(1, "x", false))) out.add("[agent] changesScreen")
        return out
    }

    /** Picking what was really said from the recogniser's guesses. */
    fun speechChecks(): List<String> {
        val out = ArrayList<String>()
        val names = listOf("Chrome", "YouTube", "Instagram", "Instamart", "WhatsApp", "Andy Fernandes", "Settings")
        val ctx = Ctx(onHome = true, hour = 10)
        val understood: (String) -> Boolean = { t -> Router.plan(Lang.normalise(t), ctx).let { p -> p.isNotEmpty() && p.none { it.startsWith("model") } } }
        fun h(vararg p: Pair<String, Float>) = p.map { SpeechPick.Heard(it.first, it.second) }
        fun t(label: String, hyps: List<SpeechPick.Heard>, want: String, sure: Boolean) {
            val c = SpeechPick.pick(hyps, names, understood)
            if (c == null || c.text != want || c.sure != sure) out.add("[speech] $label: got ${c?.text} sure=${c?.sure} (wanted $want sure=$sure)")
        }
        t("real app beats a misheard word", h("open crown" to 0.62f, "open chrome" to 0.58f), "open chrome", true)
        t("the real app's spelling wins", h("open you tube" to 0.7f, "open youtube" to 0.65f), "open youtube", true)
        t("a real app beats noise", h("opening star" to 0.6f, "open instagram" to 0.55f), "open instagram", true)
        t("two real apps, close: not sure", h("open instagram" to 0.51f, "open instamart" to 0.49f), "open instagram", false)
        t("confident is confident", h("message andy fernandes hi" to 0.93f, "message andy fernandez hi" to 0.4f), "message andy fernandes hi", true)
        t("no scores: order counts", h("open settings" to -1f, "open setting" to -1f), "open settings", true)
        if (!SpeechPick.consequential("open instagram") || SpeechPick.consequential("what time is it")) out.add("[speech] consequential")
        if (!SpeechPick.mentions("open chrome please", "Chrome") || SpeechPick.mentions("open chromecast", "Chrome")) out.add("[speech] mentions")
        return out
    }

    /** Vajra Live: the session setup and reading what Gemini's Live API sends. */
    fun liveChecks(): List<String> {
        val out = ArrayList<String>()
        val setup = LiveText.setup("gemini-4-live", null)
        for (want in listOf("\"models/gemini-4-live\"", "\"AUDIO\"", "\"tap\"", "\"open_link\"", "\"inputAudioTranscription\"", "\"sessionResumption\""))
            if (!setup.contains(want)) out.add("[live] setup lacks $want")
        val ev = LiveText.read("""{"serverContent":{"inputTranscription":{"text":"open youtube"},"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"AAAA"}}]},"turnComplete":true}}""")
        if (ev != listOf(LiveText.Event.Heard("open youtube"), LiveText.Event.Speech("AAAA"), LiveText.Event.TurnDone)) out.add("[live] read content: $ev")
        val tc = LiveText.read("""{"toolCall":{"functionCalls":[{"id":"c1","name":"tap","args":{"number":7}},{"id":"c2","name":"type_text","args":{"text":"hi","enter":true}}]}}""")
        val calls = (tc.firstOrNull() as? LiveText.Event.Tools)?.calls
        if (calls?.map { LiveText.toCmd(it) } != listOf(AgentText.Cmd.Tap(7), AgentText.Cmd.Type(null, "hi", true))) out.add("[live] tool calls: $calls")
        if (LiveText.read("""{"setupComplete":{}}""") != listOf(LiveText.Event.Ready)) out.add("[live] setup complete")
        if (LiveText.read("""{"serverContent":{"interrupted":true}}""") != listOf(LiveText.Event.Interrupted)) out.add("[live] interrupted")
        if (LiveText.read("""{"sessionResumptionUpdate":{"newHandle":"h9","resumable":true}}""") != listOf(LiveText.Event.Handle("h9"))) out.add("[live] handle")
        val resp = LiveText.toolResponse(listOf(LiveText.Result("c1", "tap", "tapped")))
        if (!resp.contains("\"functionResponses\"") || !resp.contains("\"c1\"")) out.add("[live] tool response $resp")
        return out
    }

    /** Splitting chained commands into parallel jobs. */
    fun graphChecks(): List<String> {
        val out = ArrayList<String>()
        val plan = """
            A = route here -> Dapoli
            B = contact Madhura
            C = write Tell Madhura the plan is on 8 October, we have to go, and ask if she's ready. Include this route link: {A}
            D = send whatsapp B C
        """.trimIndent()
        val nodes = GraphText.parse(plan)
        if (nodes == null) out.add("[graph] good plan refused")
        else {
            val w = GraphText.waves(nodes)!!.map { wave -> wave.map { it.id } }
            // A and B together, then C (needs A's link), then D. The span is 3 rounds, not 4 sequential jobs.
            if (w != listOf(listOf("A", "B"), listOf("C"), listOf("D"))) out.add("[graph] waves $w")
        }
        val url = GraphText.routeUrl("here -> Dapoli")
        if (url != "https://www.google.com/maps/dir/?api=1&destination=Dapoli&travelmode=driving") out.add("[graph] route $url")
        if (!GraphText.routeUrl("Andheri West -> Powai").contains("origin=Andheri+West")) out.add("[graph] route with origin")
        if (GraphText.fill("go {A} now", mapOf("A" to "x")) != "go x now") out.add("[graph] fill")
        // Unusable plans fall back to the normal path.
        fun bad(p: String, why: String) { if (GraphText.parse(p) != null) out.add("[graph] should refuse: $why") }
        bad("none", "single step")
        bad("A = route here -> Goa", "one job only")
        bad("A = contact Madhura\nB = send whatsapp A C", "missing job C")
        bad("A = write hi {B}\nB = write hi {A}", "a loop")
        bad("A = route here -> Goa\nB = write hi\nC = send whatsapp A B", "sending to a route, not a person")
        bad("A = delete everything\nB = write hi", "unknown job")
        // Any app, web page or link.
        val any = GraphText.parse("A = do In Canva, make an Instagram post saying Diwali sale 20% off\nB = contact Rahul\nC = write Tell Rahul the Diwali post is ready\nD = send google messages B C")
        if (any == null) out.add("[graph] any-app plan refused")
        else {
            if (GraphText.sendParts(any.last().args) != Triple("google messages", "B", "C")) out.add("[graph] send parts")
            if (GraphText.waves(any)!!.first().map { it.id } != listOf("A", "B", "C")) out.add("[graph] any-app waves")
        }
        if (GraphText.parse("A = link https://www.amazon.in/s?k=trimmer\nB = show A") == null) out.add("[graph] link + show refused")
        bad("A = link upi://pay?am=500\nB = show A", "unsafe link")
        if (GraphText.parse("A = agent open Swiggy and find biryani\nB = info what time does Swiggy close")?.first()?.op != "do") out.add("[graph] agent = do")
        return out
    }

    /** AI ears: when speech starts and ends, and cleaning what the transcriber returns. */
    fun earsChecks(): List<String> {
        val out = ArrayList<String>()
        fun run(levels: List<Double>): List<Pair<Int, EarsText.Event>> {
            val v = EarsText.Vad(); return levels.mapIndexedNotNull { i, l -> v.feed(l)?.let { i to it } }
        }
        val quiet = List(50) { 120.0 }
        val talk = List(60) { 3000.0 }
        val pause = List(20) { 150.0 }     // 400 ms: a pause mid-sentence
        val stop = List(40) { 150.0 }      // 800 ms: finished
        val ev = run(quiet + talk + pause + talk + stop)
        if (ev.map { it.second } != listOf(EarsText.Event.START, EarsText.Event.END)) out.add("[ears] one sentence with a pause: $ev")
        if (run(quiet + List(2) { 5000.0 } + stop).isNotEmpty()) out.add("[ears] a click is not speech")
        if (run(quiet + List(6) { 3000.0 } + stop).any { it.second == EarsText.Event.END }) out.add("[ears] a 120 ms cough is not a sentence")
        // A noisy room raises the bar.
        val noisy = List(80) { 900.0 }
        if (run(noisy + List(30) { 1500.0 }).isNotEmpty()) out.add("[ears] noise just above the room shouldn't start")
        if (run(noisy + List(30) { 6000.0 }).firstOrNull()?.second != EarsText.Event.START) out.add("[ears] speech over noise should start")
        val h = EarsText.hint(listOf("Prajwal Bakshi", "WhatsApp", "x"))
        if (!h.contains("Prajwal Bakshi") || h.contains(" x,")) out.add("[ears] hint")
        if (EarsText.clean(" Thank you. ", h) != "") out.add("[ears] Whisper's 'thank you' on silence")
        // Said TO Vajra, or the video's dialogue?
        fun dir(t: String, media: Boolean, wake: Boolean, known: Boolean, snr: Double, want: EarsText.Verdict) {
            val v = EarsText.directed(t, media, wake, known, snr); if (v != want) out.add("[ears] directed \"$t\" -> $v")
        }
        dir("open whatsapp", false, false, true, 30.0, EarsText.Verdict.ACCEPT)
        dir("I told you we should never have come here", false, false, false, 30.0, EarsText.Verdict.ACCEPT)
        dir("I told you we should never have come here", true, false, false, 6.0, EarsText.Verdict.IGNORE)
        dir("pause", true, false, true, 20.0, EarsText.Verdict.ACCEPT)
        dir("stop", true, false, true, 5.0, EarsText.Verdict.IGNORE)
        dir("vajra stop", true, true, true, 5.0, EarsText.Verdict.ACCEPT)
        dir("find the best route to dapoli and send it to madhura", true, false, false, 22.0, EarsText.Verdict.ASK_AI)
        if (EarsText.clean("Text on WhatsApp to Prajwal Bakshi that it went excellent.", h) != "Text on WhatsApp to Prajwal Bakshi that it went excellent") out.add("[ears] clean")
        return out
    }

    /** Getting ready while you talk: which app, which person, following changes of mind. */
    fun prepChecks(): List<String> {
        val out = ArrayList<String>()
        fun t(heard: String, app: String?, who: String?) {
            val p = PrepText.prep(heard)
            if (p.app != app || p.contact != who) out.add("[prep] \"$heard\" -> ${p.app}/${p.contact}, want $app/$who")
        }
        // The app is ready as soon as it's said; the name only once it's complete.
        t("text on whatsapp", "WhatsApp", null)
        t("text on whatsapp to prajwal", "WhatsApp", null)
        t("text on whatsapp to prajwal bakshi about today's plan", "WhatsApp", "prajwal bakshi")
        t("text on whatsapp to prajwal bakshi about today's plan on how we did it on youtube and it went excellent", "WhatsApp", "prajwal bakshi")
        // Changes of mind.
        t("text on whatsapp no no no telegram", "Telegram", null)
        t("text on whatsapp no no no telegram no no no youtube", "YouTube", null)
        t("whatsapp no no just normal sms", "Messages", null)
        t("message on whatsapp actually sms to mom saying i'm late", "Messages", "mom")
        t("send it on telegram not whatsapp to rahul about the trip", "Telegram", "rahul")
        t("not whatsapp telegram", "Telegram", null)
        // App names inside the message are not where to send it.
        t("tell prajwal that i watched it on youtube", null, null)
        t("message prajwal about the youtube video", null, null)
        t("whatsapp prajwal that instagram is down", "WhatsApp", "prajwal")
        // Hinglish.
        t("prajwal ko whatsapp pe message karo ki kal milte hain", "WhatsApp", "prajwal")
        t("whatsapp pe rahul ko bolo ki main late hoon", "WhatsApp", "rahul")
        // The AI's one safe step.
        fun ai(reply: String, want: PrepText.Step) { val got = PrepText.parseAi(reply); if (got != want) out.add("[prep-ai] \"$reply\" -> $got") }
        ai("open Adobe Premiere Rush", PrepText.Step.Open("Adobe Premiere Rush"))
        ai("url https://www.google.com/maps/dir/?api=1&origin=Andheri&destination=Powai&travelmode=driving",
            PrepText.Step.Url("https://www.google.com/maps/dir/?api=1&origin=Andheri&destination=Powai&travelmode=driving"))
        ai("none", PrepText.Step.None)
        ai("open none", PrepText.Step.None)
        ai("url https://wa.me/919999999999?text=hi", PrepText.Step.None)
        ai("url upi://pay?pa=x@ybl&am=500", PrepText.Step.None)
        ai("url https://shop.example.com/checkout?amount=500", PrepText.Step.None)
        ai("url intent://scan/#Intent;scheme=zxing;end", PrepText.Step.None)
        ai("Sure! I would open Maps.", PrepText.Step.None)
        // Nothing to get ready.
        t("what time is it", null, null)
        t("open settings and turn on dark theme", null, null)
        return out
    }

    /** The Conductor's judgement: who does which job, learning from results. */
    fun conductorChecks(): List<String> {
        val out = ArrayList<String>()
        val R = ConductorText.Record()
        fun c(id: String, q: Int, v: Boolean, r: ConductorText.Record = R, app: ConductorText.Record? = null) = ConductorText.Candidate(id, q, v, r, app)
        // Nothing learned yet: reputation decides; seeing the screen needs a model that can see.
        val fresh = listOf(c("claude", 92, true), c("gemini", 85, true), c("groq", 65, false), c("perplexity", 75, false))
        val r1 = ConductorText.roles(fresh, needVision = true)
        if (r1.actor != "claude" || r1.checker != "gemini") out.add("[conductor] fresh roles: $r1")
        // A fast AI wins quick jobs once it has proven fast; a slow one loses them.
        val learned = listOf(
            c("claude", 92, true, ConductorText.Record(10, 0, 4000.0)),
            c("groq", 65, false, ConductorText.Record(10, 1, 300.0)),
        )
        if (ConductorText.rank(learned, ConductorText.Job.QUICK).first() != "groq") out.add("[conductor] quick should prefer the proven fast AI")
        // Cost per useful step = time / accuracy: a 10x faster AI that's right 85% of the time beats a slow perfect one...
        if (ConductorText.rank(learned, ConductorText.Job.ACT).first() != "groq") out.add("[conductor] 300 ms at 85% should beat 4 s at 98%")
        // ...but one that's usually wrong doesn't: 1.5 s at ~38% costs ~3.9 s per useful step vs ~2.1 s.
        val sloppy = listOf(
            c("claude", 92, true, ConductorText.Record(10, 0, 2000.0)),
            c("groq", 65, false, ConductorText.Record(3, 7, 1500.0)),
        )
        if (ConductorText.rank(sloppy, ConductorText.Job.ACT).first() != "claude") out.add("[conductor] accuracy should win when the fast one is often wrong")
        // Your main AI wins a near tie.
        val tie = listOf(c("gemini", 85, true).copy(priorMs = 1000), c("chatgpt", 90, true).copy(priorMs = 1400, main = true))
        if (ConductorText.rank(tie, ConductorText.Job.ACT).first() != "chatgpt") out.add("[conductor] main AI should win a near tie")
        // First-line timing: smoothed mean and spread; hedge at about the 90th percentile, within 0.9-4 s.
        var r = ConductorText.Record()
        listOf(1000L, 1200L, 900L, 1100L, 3000L).forEach { r = r.addFirst(it) }
        val d = ConductorText.hedgeDelayMs(c("x", 80, true, r))
        if (r.firstMs !in 1200.0..2000.0 || d !in 1500L..4000L) out.add("[conductor] first-line stats ${r.firstMs}/${Math.sqrt(r.firstVar)} hedge $d")
        if (ConductorText.hedgeDelayMs(c("y", 80, true).copy(priorMs = 450)) != 900L) out.add("[conductor] hedge delay floor")
        // Rate budget (AIMD): busy halves it and pauses; reserve keeps calls for the main task.
        val b = ConductorText.Budget(10.0)
        repeat(8) { b.used(1000L + it) }
        if (!b.canUse(2000) || b.canUse(2000, reserve = 3)) out.add("[conductor] budget reserve")
        b.tooMany(3000)
        if (b.perMin != 5.0 || b.canUse(10_000) || !b.canUse(70_000)) out.add("[conductor] budget after 429: ${b.perMin}")
        // An AI that keeps failing on THIS app loses it to one that succeeds there.
        val perApp = listOf(
            c("claude", 92, true, ConductorText.Record(5, 0, 2000.0), ConductorText.Record(0, 4, 2000.0)),
            c("gemini", 85, true, ConductorText.Record(5, 0, 2000.0), ConductorText.Record(4, 0, 2000.0)),
        )
        if (ConductorText.rank(perApp, ConductorText.Job.ACT).first() != "gemini") out.add("[conductor] per-app record should count")
        // Scoreboard survives saving.
        val board = mapOf("gemini" to ConductorText.Record(3, 1, 1500.0, 900.0, 40000.0))
        if (ConductorText.decode(ConductorText.encode(board)) != board) out.add("[conductor] scoreboard round trip")
        if (ConductorText.Record().add(true, 1000).add(false, 2000) != ConductorText.Record(1, 1, 1300.0)) out.add("[conductor] record maths")
        // Model picking from a provider's list.
        val m = ConductorText.pickModels(listOf("text-embedding-3", "grok-4", "grok-4-fast", "grok-4.1", "grok-4.1-mini", "whisper-1"))
        if (m != ("grok-4.1" to "grok-4.1-mini")) out.add("[conductor] pickModels: $m")
        return out
    }

    /** Every case that Vajra gets wrong, as readable lines. Empty means all good. */
    fun failures(): List<String> = CHAINS.mapNotNull { (said, want) ->
        val got = Rules.diagramChain(said)
        if (got == want) null else "[diagram] \"$said\"\n      expected: $want\n      got:      $got"
    } + planTextChecks() + swarmChecks() + recentChecks() + agentChecks() + speechChecks() + conductorChecks() + prepChecks() + earsChecks() + graphChecks() + liveChecks() + (if (Rules.diagramChain("an online shopping system") == null) emptyList() else listOf("[diagram] a description must not be read as boxes")) +
        cases.mapNotNull { c ->
        val ctx = if (c.where == "home") Ctx(onHome = true, hour = 10) else Ctx(onHome = false, app = c.where, hour = 10)
        val plan = Router.plan(c.said, ctx).joinToString("  ||  ")
        val ok = c.expect.split(" && ").all { check ->
            // "a || b": either is fine
            check.split(" || ").any { alt ->
                if (alt.startsWith("!")) !plan.contains(alt.drop(1), ignoreCase = true) else plan.contains(alt, ignoreCase = true)
            }
        }
        if (ok) null else "[${c.where}] \"${c.said}\"\n      expected: ${c.expect}\n      got:      $plan"
    }
}
