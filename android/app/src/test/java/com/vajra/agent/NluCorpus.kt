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
# Everyday ways of saying it (Dec 19 2026: "send a whatsapp message to X" picked a contact called "message")
home | send a whatsapp message to prajwal saying i'll be late | message(name=prajwal, channel=whatsapp, what=i'll be late)
home | send a text message to mom saying i'm home | message(name=mom, && what=i'm home)
home | send an sms message to mom saying i reached | message(name=mom, channel=sms, what=i reached)
home | send a message on whatsapp to mom saying i reached | message(name=mom, channel=whatsapp, what=i reached)
home | tell prajwal i'll be late on whatsapp | message(name=prajwal, channel=whatsapp, what=i'll be late
home | send hi to prajwal on whatsapp | message(name=prajwal, channel=whatsapp, what=hi)
home | message prajwal and tell him i'll be late | message(name=prajwal, channel=whatsapp, what=i'll be late) && !name2
home | send a message to rahul and tell him the report is ready | message(name=rahul, channel=whatsapp, what=the report is ready)
home | let mom know i'm on my way | message(name=mom, channel=whatsapp, what=i'm on my way)
home | let me know the time | !message(
home | whatsapp karo prajwal ko ki main late hoon | message(name=prajwal, channel=whatsapp, what=main late hoon
home | prajwal ko whatsapp karo ki main late hoon | message(name=prajwal, channel=whatsapp, what=main late hoon
home | Suresh ko message karo ki the meeting is moved to 4 | message(name=Suresh, channel=whatsapp, what=the meeting is moved to 4
home | tell Mom the meeting is moved to 4 on whatsapp | message(name=Mom, channel=whatsapp, what=the meeting is moved to 4
home | message Karthik and tell them good night | message(name=Karthik && what=good night && !model
home | message Aisha saying lunch at 1? | what=lunch at 1?
home | call Arjun now | call(who=Arjun, video=false
home | brightness 40% now | brightness(pct=40
home | pause now | media_key(key=pause
home | please the wifi band karo now | setting(thing=wi && want=off
home | dark theme chalu karo | setting(thing=dark && want=on
home | google pe weather in delhi search karo | web_search(q=weather in delhi
home | buy it now | !media_key
home | whatsapp kholo aur prajwal ko hi bhejo | open(explicit_app=true, name=WhatsApp) && message(name=prajwal, channel=whatsapp, what=hi)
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
WhatsApp | send the best route | !inapp:type_send
WhatsApp | send the best route from dapoli to mumbai | !inapp:type_send
WhatsApp | send directions on google maps | !inapp:type_send
WhatsApp | say the meeting is moved to 4 | inapp:type_send(text=the meeting is moved to 4)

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
home | play a video | media_key(key=play)
home | play video | media_key(key=play)
home | play the song again | media_key(key=play)
home | play it again | media_key(key=play)
home | play some music | media_key(key=play)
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
home | check the weather | weather(
home | send my log | log_send
home | upload the logs now | log_send
home | tell me the weather today | weather(
home | opened youtube | intent:open(explicit_app=true, name=youtube)
home | opening whatsapp | intent:open(explicit_app=true, name=WhatsApp)
home | opening hours of dmart | !intent:open(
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
    /** Tap/type by name, rubbing, the task card and the tool atlas (Dec 18 2026). */
    fun toolChecks(): List<String> {
        val out = ArrayList<String>()
        fun t(line: String, want: AgentText.Cmd) { val got = AgentText.parse(line); if (got != want) out.add("[names] \"$line\" -> $got (expected $want)") }
        t("tap @\"Send\"", AgentText.Cmd.TapName("Send"))
        t("Tap @“See more”", AgentText.Cmd.TapName("See more"))
        t("long press @\"Hi there\"", AgentText.Cmd.TapName("Hi there", long = true))
        t("type @\"Search\" \"lofi music\" enter", AgentText.Cmd.TypeName("Search", "lofi music", true))
        t("type @\"Message\" \"Kal milte hain, 5 baje\"", AgentText.Cmd.TypeName("Message", "Kal milte hain, 5 baje", false))
        t("rub 400,300 460,340", AgentText.Cmd.Rub(400, 300, 460, 340))
        t("erase 460,340 400,300", AgentText.Cmd.Rub(400, 300, 460, 340))
        t("tap #7", AgentText.Cmd.Tap(7))
        val labels = mapOf(1 to "Back", 2 to "Search", 3 to "Message", 4 to "Send", 5 to "Send money", 6 to "See more replies", 7 to "Eraser tool")
        fun r(name: String, want: Int?) { val got = AgentText.resolve(name, labels); if (got != want) out.add("[resolve] \"$name\" -> $got (expected $want)") }
        r("Send", 4); r("send", 4); r("See more", 6); r("eraser", 7); r("message box", 3); r("Settings", null); r("", null)
        val z = AgentText.zigzag(0f, 0f, 100f, 50f, 10f)
        if (z.size != 12 || z.first() != (0f to 0f) || z.last().second != 50f) out.add("[rub] zigzag covers the box in rows: $z")
        // Task card
        val card = TaskCard.parse("""Sure: {"steps":[{"action":"send message","app":"WhatsApp","target":"Prajwal Bakshi","search":"","text":"कल मिलते हैं","language":"Hindi"}]}""")
        if (card == null || card.steps[0].text != "कल मिलते हैं" || card.steps[0].target != "Prajwal Bakshi") out.add("[card] parse: $card")
        else {
            if (!TaskCard.allows(card, "Prajwal")) out.add("[card] searching the contact's name must be allowed")
            if (!TaskCard.allows(card, "कल मिलते हैं")) out.add("[card] the exact text must be allowed")
            if (TaskCard.allows(card, "send this in Hindi to Prajwal")) out.add("[card] the instruction must never be typed")
            if (!card.describe().contains("exact text to type: \"कल मिलते हैं\"")) out.add("[card] describe: ${card.describe()}")
        }
        if (TaskCard.parse("no json here") != null) out.add("[card] garbage must give null")
        if (!TaskCard.needed("text Prajwal that I'm running late")) out.add("[card] a message needs a card")
        if (TaskCard.needed("open settings")) out.add("[card] open settings needs no card")
        // Tool atlas
        fun m(label: String, want: String?) { val got = ToolAtlas.match(label)?.name; if (got != want) out.add("[atlas] \"$label\" -> $got (expected $want)") }
        m("Eraser", "Eraser"); m("Paint bucket", "Fill"); m("Pencil", "Pen"); m("Rectangle", "Shapes"); m("Undo", "Undo"); m("Clear canvas", "Clear"); m("Send", null)
        if (!ToolAtlas.relevant("erase the eyes", emptyList())) out.add("[atlas] erasing is a drawing task")
        if (!ToolAtlas.relevant("make it nicer", listOf("Pencil", "Eraser", "Undo", "Send"))) out.add("[atlas] a toolbar of tools means a drawing app")
        if (ToolAtlas.relevant("send hi to Madhura", listOf("Send", "Back"))) out.add("[atlas] messaging isn't drawing")
        // Finger language
        t("finger 500,500 hold 600 to 500,200 300,200 over 700", AgentText.Cmd.Finger(listOf(500 to 500, 500 to 200, 300 to 200), 600, 700))
        t("finger 120,880", AgentText.Cmd.Finger(listOf(120 to 880), 0, 60))
        t("press 400 600 for 1200 ms", AgentText.Cmd.Finger(listOf(400 to 600), 0, 1200))
        t("double tap #9", AgentText.Cmd.DoubleTap(9, null, 0, 0))
        t("double tap @\"Photo 3\"", AgentText.Cmd.DoubleTap(null, "Photo 3", 0, 0))
        t("double-tap 500 400", AgentText.Cmd.DoubleTap(null, null, 500, 400))
        t("swipe 500 800 to 500 200 fast", AgentText.Cmd.Flick(500, 800, 500, 200, true))
        t("swipe 100 500 to 900 500 slow", AgentText.Cmd.Flick(100, 500, 900, 500, false))
        t("swipe down", AgentText.Cmd.Scroll("down"))
        t("pinch out at 500 450", AgentText.Cmd.TwoFinger("pinch out", 500, 450))
        t("zoom in", AgentText.Cmd.TwoFinger("pinch out", 500, 500))
        t("twist right", AgentText.Cmd.TwoFinger("twist right", 500, 500))
        val (fa, fb) = AgentText.twoFingers("pinch out", 500f, 500f, 1000f)
        if (fa.first().first <= fa.last().first) out.add("[finger] pinch out: fingers must move apart")
        // Muscle memory
        val pc = TaskCard.parse("""{"steps":[{"action":"Send a message","app":"WhatsApp","target":"Prajwal Bakshi","text":"see you at 5"}]}""")!!
        val pc2 = TaskCard.parse("""{"steps":[{"action":"send message","app":"whatsapp","target":"Madhura","text":"on my way"}]}""")!!
        if (Paths.key(pc) != Paths.key(pc2)) out.add("[paths] same kind of task must share a key: ${Paths.key(pc)} vs ${Paths.key(pc2)}")
        val ps = Paths.slots(pc)
        val lab = mapOf(3 to "Search", 7 to "Prajwal Bakshi, 2 unread", 9 to "Message", 11 to "Send")
        val rec = listOf(
            Paths.step(AgentText.Cmd.Open("WhatsApp"), lab, ps),
            Paths.step(AgentText.Cmd.Tap(3), lab, ps),
            Paths.step(AgentText.Cmd.Type(3, "Prajwal Bakshi", false), lab, ps),
            Paths.step(AgentText.Cmd.Tap(7), lab, ps),
            Paths.step(AgentText.Cmd.Type(9, "see you at 5", false), lab, ps),
            Paths.step(AgentText.Cmd.Tap(11), lab, ps))
        val want = listOf("open WhatsApp", "tap @\"Search\"", "type @\"Search\" \"{target1}\"", "tap @\"{target1}\"", "type @\"Message\" \"{text1}\"", "tap @\"Send\"")
        if (rec != want) out.add("[paths] recorded $rec")
        else {
            val again = rec.map { Paths.fill(it!!, Paths.slots(pc2)) }
            if (again[3] != "tap @\"Madhura\"" || again[4] != "type @\"Message\" \"on my way\"") out.add("[paths] replay filled: $again")
            if (AgentText.parse(again[4]) != AgentText.Cmd.TypeName("Message", "on my way", false)) out.add("[paths] replayed line must parse: ${again[4]}")
            if (!Paths.fits(rec.filterNotNull(), Paths.slots(pc2))) out.add("[paths] a card with a name and text fits")
            val noText = TaskCard.parse("""{"steps":[{"action":"send message","app":"whatsapp","target":"Madhura"}]}""")!!
            if (Paths.fits(rec.filterNotNull(), Paths.slots(noText))) out.add("[paths] never replay a message with no text to fill")
        }
        if (Paths.step(AgentText.Cmd.TapXY(10, 10), lab, ps) != null) out.add("[paths] positions aren't replayable")
        // Short list
        val sl = AgentText.shortlist("send see you at 5 to Prajwal", pc.typeable, mapOf(1 to "Back", 2 to "Archived", 3 to "Prajwal Bakshi", 4 to "Search", 5 to "Prajwal's mom"))
        if (sl.firstOrNull() != 3) out.add("[shortlist] the named contact first: $sl")
        // Freefall parts: resolver with roles/ordinals/pop-ups, zoom mapping, notes
        val screen = listOf("Active app: x",
            "[1] ImageButton: Back (tap) @50,60", "[2] EditText: Search (tap,input) @500,60", "[3] TextView: Search @500,200",
            "[4] ViewGroup: Lofi beats · 2M views (tap) @500,300", "[5] ViewGroup: Rain sounds · 1M views (tap) @500,450",
            "[6] ViewGroup: Jazz cafe · 3M views (tap) @500,600", "[7] Button: OK (tap) @300,950", "[8] Button: OK (tap,popup) @600,500",
            "[9] Switch: Wi-Fi (tap,on) @850,700").joinToString("\n")
        val sl2 = AgentText.labels(screen); val si = AgentText.infos(screen)
        fun rr(name: String, want: Int?) { val got = AgentText.resolve(name, sl2, si); if (got != want) out.add("[resolve2] \"$name\" -> $got (expected $want)") }
        rr("the search field", 2); rr("second result", 5); rr("the first video", 4); rr("last result", 6); rr("OK", 8); rr("wifi switch", 9); rr("Back button", 1)
        // From the Dec 18 emulator run: loose matches tapped the wrong thing
        val form = "Active app: c\n[1] TextView: First name @200,300\n[2] EditText: First name (tap,input) @500,300\n[3] Button: Show more name fields (tap) @800,300\n[4] TextView: Adaptive brightness (tap) @500,400\n[5] TextView: Brightness level (tap) @500,500"
        val fl = AgentText.labels(form); val fi = AgentText.infos(form)
        if (AgentText.resolve("First name field", fl, fi) != 2) out.add("[resolve3] typing goes to the First name box")
        if (AgentText.resolve("Show name", fl) != null && AgentText.resolve("Show name", fl) != 3) out.add("[resolve3] show name")
        if (AgentText.resolve("Brightness level", fl, fi) != 5) out.add("[resolve3] Brightness level is not Adaptive brightness")
        if (AgentText.resolve("first name details", mapOf(3 to "Show more name fields")) != null) out.add("[resolve3] half the words is not a match")
        if (si[8]?.flags?.contains("popup") != true || si[2]?.y != 60) out.add("[infos] flags/positions: ${si[8]} ${si[2]}")
        t("zoom 400,300 600,450", AgentText.Cmd.Zoom(400, 300, 600, 450))
        t("note \"OTP screen needs the user\"", AgentText.Cmd.Note("OTP screen needs the user"))
        val zb = AgentText.Cmd.Zoom(400, 300, 600, 500)
        if (AgentText.unzoom(AgentText.Cmd.TapXY(500, 500), zb) != AgentText.Cmd.TapXY(500, 400)) out.add("[zoom] centre of the box maps to its middle")
        if (AgentText.unzoom(AgentText.Cmd.Rub(0, 0, 1000, 1000), zb) != AgentText.Cmd.Rub(400, 300, 600, 500)) out.add("[zoom] rub over the whole zoom = the box")
        if (AgentText.unzoom(AgentText.Cmd.Tap(4), zb) != AgentText.Cmd.Tap(4)) out.add("[zoom] numbered taps are unchanged")
        // Acting in the pause (Freefall's "request already complete"), by our own rules
        fun cn(t: String, want: Boolean) { val n = Lang.normalise(t); val got = EarsText.completeNow(n, Router.plan(n, Ctx(onHome = true, app = ""))); if (got != want) out.add("[early] \"$t\" complete=$got (expected $want)") }
        cn("pause", true); cn("volume up", true); cn("open whatsapp", true); cn("what time is it", true)
        cn("text Prajwal on WhatsApp that I'm late", false); cn("open whatsapp and", false); cn("send a message to", false)
        cn("find the cheapest flight to Delhi for tomorrow evening please", false)
        // UI-Venus-2 adapter
        fun v(reply: String, want: AgentText.Cmd) { val got = VenusText.toCmd(VenusText.actionText(reply)); if (got != want) out.add("[venus] \"$reply\" -> $got (expected $want)") }
        v("<think>tap search</think>\n<action>Click(point=(512, 88))</action>", AgentText.Cmd.TapXY(512, 88))
        v("<action>Type(content='Kal milte hain, it\\'s 5 pm')</action>", AgentText.Cmd.Type(null, "Kal milte hain, it's 5 pm", false))
        v("<action>Swipe(start=(500, 800), end=(500, 200))</action>", AgentText.Cmd.Flick(500, 800, 500, 200, false))
        v("<action>Drag(start=(100, 500), end=(900, 500))</action>", AgentText.Cmd.Drag(null, 100, 500, null, 900, 500))
        v("<action>LongPress(point=(300, 400))</action>", AgentText.Cmd.Finger(listOf(300 to 400), 0, 800))
        v("<action>LaunchApp(app='WhatsApp')</action>", AgentText.Cmd.Open("WhatsApp"))
        v("<action>PressEnter()</action>", AgentText.Cmd.Key("enter"))
        v("<action>PressBack()</action>", AgentText.Cmd.Key("back"))
        v("<action>Finished(content='Sent the message to Prajwal.')</action>", AgentText.Cmd.Done("Sent the message to Prajwal."))
        v("<action>CallUser(content='Which Prajwal?')</action>", AgentText.Cmd.Ask("Which Prajwal?"))
        v("Click(box=(100, 200, 300, 400))", AgentText.Cmd.TapXY(200, 300))
        v("<action>Wait()</action>", AgentText.Cmd.Wait)
        if (VenusText.toCmd("GetScreenshot()") !is AgentText.Cmd.Unknown) out.add("[venus] saving screenshots is not allowed")
        if (!VenusText.system("send hi", pc).contains("exact text to type: \"see you at 5\"")) out.add("[venus] the prompt carries the card's exact text")
        // Planner, spoken approvals, spoken PIN (Dec 19 2026)
        val plan = MultiText.parse("""{"steps":[
          {"say":"directions from home to work","kind":"shortcut","out":""},
          {"say":"what is the travel time and route shown","kind":"read","out":"route"},
          {"say":"send whatsapp message to Prajwal saying Best route to work: {route}","kind":"shortcut","out":""},
          {"say":"set an alarm for 9:30 am tomorrow","kind":"shortcut","out":""},
          {"say":"pay Madhura 5000 rupees on gpay","kind":"eyes","out":""}]}""")
        if (plan == null || plan.size != 5) out.add("[plan] parse: $plan")
        else {
            if (plan[1].kind != MultiText.Kind.READ || plan[1].out != "route") out.add("[plan] read step")
            if (!plan[4].money || plan[2].money) out.add("[plan] money only for the payment")
            if (MultiText.fill(plan[2].say, mapOf("route" to "28 min via WEH")) != "send whatsapp message to Prajwal saying Best route to work: 28 min via WEH") out.add("[plan] fill")
            val sumOk = MultiText.summary(plan.take(2).map { it to "28 min" })
            if (!sumOk.startsWith("Done:")) out.add("[plan] summary $sumOk")
            val sumBad = MultiText.summary(listOf(plan[0] to "Showing the route", plan[4] to "Cancelled: you didn't approve the payment."))
            if (!sumBad.contains("pay Madhura") || !sumBad.contains("didn't work")) out.add("[plan] failed summary $sumBad")
        }
        // No planning call when every part is an instant rule; words, searches and questions still plan.
        for (c in listOf("set an alarm for 6:45 am and then set a timer for 10 minutes and turn on dark mode",
                "turn on bluetooth and set brightness to 80 percent and open the clock", "set a timer for 5 minutes and open youtube",
                "send sms to 5556 saying hi and set an alarm for 7 am", "find the best route from Dadar to Bandra and set a timer for 5 minutes",
                "open youtube and search for lofi music", "make the screen stay on for 2 minutes then switch on screen rotation"))
            if (!Router.allInstant(c)) out.add("[plan] all instant: $c -> ${Router.plan(c)}")
        // A step that uses another step's result, or one only the AI can do, still plans.
        for (c in listOf("find the best route from Dadar to Bandra then send the travel time by sms to 5556", "set a timer for 5 minutes",
                "open chrome and search google for weather in Mumbai then tell me the temperature shown",
                "set a timer for 5 minutes and open the clock and add Paris to world clock"))
            if (Router.allInstant(c)) out.add("[plan] needs the planner: $c")
        // Acting while you talk: a part runs once you've moved on to the next; only safe, instant parts; order kept.
        run {
            fun r(t: String, done: Int = 0) = ReactiveText.runnable(t, done)
            if (r("set an alarm for 7 and then turn on dark") != listOf("set an alarm for 7")) out.add("[reactive] alarm while talking: ${r("set an alarm for 7 and then turn on dark")}")
            if (r("set an alarm for 7 and") != emptyList<String>()) out.add("[reactive] '7 and' may continue (7 and 30)")
            if (r("turn on bluetooth and set brightness to 40 percent and open") != listOf("turn on bluetooth")) out.add("[reactive] one-word tail: ${r("turn on bluetooth and set brightness to 40 percent and open")}")
            if (r("set a timer for 5 minutes then send sms to 5556 saying hi and turn on the torch") != listOf("set a timer for 5 minutes"))
                out.add("[reactive] stops at a message: ${r("set a timer for 5 minutes then send sms to 5556 saying hi and turn on the torch")}")
            if (r("send sms to 5556 saying hi and then set an alarm for 7") .isNotEmpty()) out.add("[reactive] nothing before the message ends")
            if (r("call mom and then turn on the torch").isNotEmpty()) out.add("[reactive] a call waits")
            if (r("set an alarm for 7 and then turn on dark mode and open youtube", 1) != listOf("turn on dark mode")) out.add("[reactive] continues after 1 done")
            if (ReactiveText.remaining("set an alarm for 7 and then turn on dark mode", 1) != "turn on dark mode") out.add("[reactive] remaining: ${ReactiveText.remaining("set an alarm for 7 and then turn on dark mode", 1)}")
            if (r("wifi chalu karo and then youtube kholo and set") != listOf("turn on wifi")) out.add("[reactive] hinglish: ${r("wifi chalu karo and then youtube kholo and set")}")
            // Audit (Dec 20 2026): no media keys or volume early (a half-heard "play"/"volume" made sounds); one sentence at a time.
            if (r("play the next song and then set an alarm for 7").isNotEmpty()) out.add("[reactive] no media key early")
            if (r("turn the volume up and then turn on the torch").isNotEmpty()) out.add("[reactive] no volume early")
            if (!ReactiveText.sameSentence("set an alarm for 7 and", "Set an alarm for 7 and then turn on dark mode")) out.add("[reactive] same sentence")
            if (ReactiveText.sameSentence("set an alarm for 7 and then", "open youtube and play lofi")) out.add("[reactive] different sentence")
        }
        if (Router.plan("turn off acting while I talk").firstOrNull()?.contains("vajra_setting(name=reactive, on=false)") != true) out.add("[reactive] voice switch: ${Router.plan("turn off acting while I talk")}")
        // Understand first (Dec 20 2026, Harshad: "open WhatsApp" opens at once; "message this person" must use the chat on
        // screen; never a random person or random words).
        run {
            fun reflex(c: String) = UnderstandText.reflex(Router.plan(c), Intents.clauses(Lang.normalise(c)).size)
            for (c in listOf("open whatsapp", "whatsapp kholo", "volume up", "turn on the torch", "go back", "set an alarm for 7 am", "set a timer for 5 minutes", "what time is it"))
                if (!reflex(Lang.normalise(c))) out.add("[understand] reflex: $c -> ${Router.plan(Lang.normalise(c))}")
            for (c in listOf("message this person saying I'm on my way", "send him the best route", "tell Prajwal I'll be late", "reply ok",
                    "open whatsapp and message Riya saying hi", "send the best route from Dapoli to Pune to Madhura", "message Rajwal"))
                if (reflex(Lang.normalise(c))) out.add("[understand] must be understood, not a reflex: $c")
            val p = UnderstandText.parse("""Sure: {"for_vajra":true,"question":"","steps":[{"do":"open","app":"WhatsApp"},{"do":"message","person":"this person","app":"whatsapp","text":"I'm on my way","compose":false}]}""")
            if (p == null || p.steps.size != 2 || p.steps[1].person != "this person" || p.steps[1].text != "I'm on my way") out.add("[understand] parse: $p")
            if (p != null && !UnderstandText.isPronoun(p.steps[1].person)) out.add("[understand] 'this person' is the chat on screen")
            val said = "okay message this person saying I'm on my way"
            if (p != null && UnderstandText.messageProblem(p.steps[1], said) != null) out.add("[understand] own words pass")
            // Words the user never said are refused in code even if the AI wrote them.
            val bad = UnderstandText.Step("message", person = "Prajwal", text = "Hey Prajwal! Hope you're doing well, let's catch up soon")
            if (UnderstandText.messageProblem(bad, "tell Prajwal I'll be late") == null) out.add("[understand] invented words must be refused")
            if (UnderstandText.messageProblem(UnderstandText.Step("message", person = "Prajwal", text = ""), "message Prajwal") == null) out.add("[understand] no words -> ask")
            if (UnderstandText.messageProblem(UnderstandText.Step("message", person = "", text = "hi"), "send hi") == null) out.add("[understand] no person -> ask")
            if (UnderstandText.messageProblem(UnderstandText.Step("message", person = "Riya", text = "ask if she is free tomorrow", compose = true), "ask Riya if she is free tomorrow") != null) out.add("[understand] described message is written")
            val n = UnderstandText.parse("""{"for_vajra":false,"steps":[]}""")
            if (n == null || n.forVajra) out.add("[understand] not for Vajra")
            val q = UnderstandText.parse("""{"for_vajra":true,"question":"What should I send to Prajwal?","steps":[{"do":"teleport"}]}""")
            if (q == null || q.steps.isNotEmpty() || q.question.isBlank()) out.add("[understand] unknown steps dropped, question kept: $q")
            if (!UnderstandText.context("WhatsApp", "Prajwal", listOf("You said: \"open whatsapp\"")).contains("Screen title (the open chat or page): Prajwal")) out.add("[understand] context")
        }
        // Checked on screen (Dec 20 2026, Harshad: "it says the action is done, but it is still not done").
        run {
            if (VerifyText.parse("NOT DONE: Wi-Fi switch still shows off").kind != VerifyText.Kind.NOT_DONE) out.add("[verify] not done")
            if (VerifyText.parse("**DONE:** chat shows the message sent").kind != VerifyText.Kind.DONE) out.add("[verify] done")
            if (VerifyText.parse("CAN'T TELL: music plays in the background").kind != VerifyText.Kind.UNSURE) out.add("[verify] unsure")
            if (VerifyText.parse("").kind != VerifyText.Kind.UNSURE) out.add("[verify] empty reply is unsure")
            if (!VerifyText.needsCheck("Done.", listOf("everyday:setting(thing=wifi, want=on)"), false)) out.add("[verify] a switch is checked")
            if (VerifyText.needsCheck("It's 10:30 pm.", listOf("everyday:time"), false)) out.add("[verify] a question isn't checked")
            if (VerifyText.needsCheck("Question: What should I send?", emptyList(), false)) out.add("[verify] a question back isn't checked")
            if (VerifyText.needsCheck("failed: no AI", emptyList(), false)) out.add("[verify] a failure isn't checked")
            if (VerifyText.needsCheck("Done.", listOf("everyday:setting(thing=wifi, want=on)"), true)) out.add("[verify] never on a PIN/password request")
            if (VerifyText.safeToRetry("message Prajwal saying hi", "Sent to Prajwal: \"hi\"", emptyList())) out.add("[verify] never send twice")
            if (VerifyText.safeToRetry("call mom", "Calling Mom.", listOf("everyday:call(name=mom)"))) out.add("[verify] never call twice")
            if (!VerifyText.safeToRetry("turn on wifi", "Done.", listOf("everyday:setting(thing=wifi, want=on)"))) out.add("[verify] a switch can be tried again")
            val nd = VerifyText.report("Done.", VerifyText.Verdict(VerifyText.Kind.NOT_DONE, "Wi-Fi still off"))
            if (!nd.startsWith("Not done yet: Wi-Fi still off") || VerifyText.needsCheck(nd, emptyList(), false)) out.add("[verify] honest report: $nd")
            if (!VerifyText.report("Turned on Wi-Fi.", VerifyText.Verdict(VerifyText.Kind.DONE, "switch shows on")).contains("Checked on screen: switch shows on")) out.add("[verify] checked report")
            if (!LiveText.PROMPT.contains("Not done yet")) out.add("[verify] Live is told about 'Not done yet'")
        }
        // Long tasks (Dec 20 2026, Harshad: "play 2048" played a YouTube video; drawing/editing stopped after 15 turns).
        for (c in listOf("play 2048", "play 2048 for me", "play sudoku", "play chess", "play the snake game"))
            if (Router.plan(c).any { it.contains("play_media") }) out.add("[long] a game isn't a video: $c -> ${Router.plan(c)}")
        for (c in listOf("play 2048 until the game is over", "draw a cat in excalidraw", "edit this photo and make it brighter", "solve this sudoku",
                "colour the petals red", "crop this picture and save it"))
            if (!AgentText.longTask(c)) out.add("[long] long task: $c")
        for (c in listOf("play shape of you on spotify", "play the next song", "open settings", "send hi to Riya", "play a video on youtube"))
            if (AgentText.longTask(c)) out.add("[long] not a long task: $c")
        if (Router.plan("play shape of you").none { it.contains("play_media") }) out.add("[long] songs still play: ${Router.plan("play shape of you")}")
        // Phrasings found by the 1,000-scenario run.
        for ((c, want) in listOf(
            "show Dadar on the map" to "site_search(site=maps, q=Dadar)",
            "find Thane on google maps" to "site_search(site=maps, q=Thane)",
            "find the best route from Pune to Kurla" to "route(from=pune, place=kurla)",
            "navigate from Kurla to Juhu" to "route(from=kurla, place=juhu)",
            "play meditation music on youtube" to "play_media(what=meditation music, where=youtube)",
            "google time in London" to "web_search(q=time in London)",
            "switch on screen rotation" to "setting(thing=auto rotate, want=on)",
            "switch on power saving mode" to "setting(thing=battery saver, want=on)",
            "silence notifications with do not disturb" to "setting(thing=do not disturb, want=on)",
            "dark mode on karo" to "setting(thing=dark mode, want=on)",
            "light mode please" to "setting(thing=dark mode, want=off)",
            "make the screen 75 percent bright" to "brightness(pct=75)",
            "make the screen stay on for 2 minutes" to "screen_timeout(min=2)",
            "set screen timeout to 30 seconds" to "screen_timeout(sec=30)",
            "make the font size larger" to "font_size(scale=1.15)",
            "send a message to 5556 that says running late" to "message(name=5556, channel=sms, what=running late)",
        )) { val got = Router.plan(c).joinToString(" || "); if (!got.contains(want, ignoreCase = true)) out.add("[1000] $c -> $got (want $want)") }
        run {
            val p = Router.plan("send sms to 5554 saying call me when free, after that what is 87 plus 5 then open the clock and add London to world clock").joinToString(" || ")
            if (!p.contains("message(name=5554, channel=sms, what=call me when free)") || !p.contains("calc(value=92)")) out.add("[1000] message then more: $p")
        }
        // The app map: screens, roads, routes, the screen a request is about, and nothing private kept.
        run {
            val m = AppMapText()
            val set = "com.android.settings"
            m.see(AppMapText.Node("$set|settings", set, "Settings", setOf("network & internet", "display", "battery")))
            m.see(AppMapText.Node("$set|display", set, "Display", setOf("brightness level", "dark theme", "screen timeout", "font size")))
            m.see(AppMapText.Node("$set|screen timeout", set, "Screen timeout", setOf("30 seconds", "2 minutes")))
            m.record("$set|settings", "$set|display", "Display", true)
            m.record("$set|display", "$set|screen timeout", "Screen timeout", true)
            m.record("$set|settings", "$set|battery", "Battery", false)
            val r = m.route("$set|settings", "$set|screen timeout")
            if (r?.map { it.tap } != listOf("Display", "Screen timeout")) out.add("[map] route $r")
            if (m.route("$set|settings", "$set|battery") != null) out.add("[map] an untrusted road is not used")
            val t = m.target("change the screen timeout to 2 minutes", set)
            if (t?.key != "$set|screen timeout" && t?.key != "$set|display") out.add("[map] target ${t?.key}")
            if (m.target("order a pizza", set) != null) out.add("[map] nothing fits a pizza")
            val back = AppMapText().load(m.save())
            if (back.route("$set|settings", "$set|screen timeout")?.size != 2) out.add("[map] save/load")
            val els = "Active app: $set\n[1] TextView: Display @500,90\n[2] LinearLayout: Screen timeout · After 30 seconds (tap) @500,400\n[3] TextView: Call 9876543210 @500,600\n[4] TextView: a@b.com @500,700"
            val (key, title) = AppMapText.key(set, els)
            if (key != "$set|display" || title != "Display") out.add("[map] key $key / $title")
            val kept = AppMapText.keepLabels(els)
            if ("screen timeout" !in kept || kept.any { it.contains("9876") || it.contains("@") }) out.add("[map] labels kept $kept")
            if (AppMapText.tapName("Screen timeout · After 30 seconds") != "Screen timeout") out.add("[map] tap name")
        }
        if (!MultiText.failed("Opened Bluetooth settings, but I couldn't flip the switch.")) out.add("[plan] an admitted failure is a failure")
        if (MultiText.failed("Showing the route and travel time from home to work.")) out.add("[plan] a route shown is not a failure")
        if (!MultiText.worth("set an alarm for 6:45 am tomorrow and then set a timer for 10 minutes and also turn on dark mode")) out.add("[plan] alarm+timer+dark mode is a plan")
        if (!MultiText.worth("find the best route between home and work then send it to Prajwal and Hemant on whatsapp and set an alarm")) out.add("[plan] long request is worth planning")
        if (MultiText.worth("open whatsapp")) out.add("[plan] one command isn't")
        if (MultiText.worth("send a whatsapp message to prajwal saying i'll be late")) out.add("[plan] one message is instant, no planning call")
        if (!MultiText.worth("send a message to prajwal saying hi then open maps and search for dadar")) out.add("[plan] message + more is still planned")
        // the route shortcut
        val rt = Rules.everyday("directions from home to work", Ctx(onHome = true, app = ""))
        if (rt?.kind != "route" || rt["from"] != "home" || rt["place"] != "work") out.add("[route] directions from home to work -> $rt")
        val gs = Rules.everyday("search google for weather in mumbai", Ctx(onHome = true, app = ""))
        if (gs?.kind != "site_search" || gs["site"] != "google" || gs["q"] != "weather in mumbai") out.add("[search] search google for -> $gs")
        val rt2 = Rules.everyday("best route between home and office", Ctx(onHome = true, app = ""))
        if (rt2?.kind != "route" || rt2["from"] != "home") out.add("[route] best route between -> $rt2")
        fun ap(said: String, money: Boolean, want: Boolean?) { val got = Voice.answer(said, money); if (got != want) out.add("[approve] \"$said\" money=$money -> $got (expected $want)") }
        ap("approve", true, true); ap("I approve", true, true); ap("yes, send it", true, true); ap("haan bhej do", true, true)
        ap("ok", true, null); ap("yeah", true, null); ap("cancel", true, false); ap("no don't", true, false)
        ap("yes", false, true); ap("ok", false, true); ap("approve", false, true); ap("nahi", false, false); ap("what?", false, null)
        fun pd(said: String, want: String?) { val got = Voice.digits(said)?.let { String(it) }; if (got != want) out.add("[pin] \"$said\" -> $got (expected $want)") }
        pd("one two three four", "1234"); pd("1 2 3 4 5 6", "123456"); pd("my pin is double five eight nine", "5589")
        pd("ek do teen char", "1234"); pd("one two", null); pd("hello", null)
        if (!Voice.pinScreen("Enter 4-digit UPI PIN", (0..9).map { "$it" } + "✓")) out.add("[pin] UPI PIN pad")
        if (Voice.pinScreen("Dial pad", (0..9).map { "$it" })) out.add("[pin] a dialer isn't a PIN screen")
        // Relay of free AIs
        if (!ConductorText.dailyLimit("Rate limit exceeded: free-models-per-day. Add 10 credits")) out.add("[relay] OpenRouter daily cap")
        if (!ConductorText.dailyLimit("Quota exceeded for metric: generate_content_free_tier_requests, limit: 250, GenerateRequestsPerDayPerProjectPerModel")) out.add("[relay] Gemini daily quota")
        if (ConductorText.dailyLimit("Rate limit reached for requests per minute")) out.add("[relay] per-minute is not daily")
        if (ConductorText.relay("gemini", listOf("gemini", "openrouter", "groq"), emptySet(), emptySet()) != listOf("gemini")) out.add("[relay] yours first while it has allowance")
        if (ConductorText.relay("gemini", listOf("gemini", "openrouter", "groq"), setOf("gemini"), emptySet()) != listOf("openrouter", "groq")) out.add("[relay] used up -> next ones")
        if (ConductorText.relay("gemini", listOf("gemini", "openrouter"), emptySet(), setOf("gemini")) != listOf("openrouter", "gemini")) out.add("[relay] busy this minute -> next first, yours after")
        if (ConductorText.relay("gemini", listOf("gemini"), setOf("gemini"), emptySet()) != listOf("gemini")) out.add("[relay] the only AI stays even when used up")
        val back = ConductorText.allowanceBack(86_400_000L * 10 + 5_000L, "openrouter")
        if (back != 86_400_000L * 11 + 60_000L) out.add("[relay] OpenRouter's allowance returns at midnight UTC")
        val g = ToolAtlas.guide()
        if (!g.contains("Eraser") || !g.contains("rub") || !g.contains("Never use Clear")) out.add("[atlas] guide missing how-to")
        return out
    }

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
        // Freehand drawing and real drag-and-drop.
        t("draw 100,200 150,180 200,200", AgentText.Cmd.Draw(listOf(100 to 200, 150 to 180, 200 to 200)))
        t("draw (300,300) (320,340)", AgentText.Cmd.Draw(listOf(300 to 300, 320 to 340)))
        t("drag 100 500 to 900 500", AgentText.Cmd.Drag(null, 100, 500, null, 900, 500))
        t("drag #4 to #9", AgentText.Cmd.Drag(4, 0, 0, 9, 0, 0))
        t("drag #4 to 500,700", AgentText.Cmd.Drag(4, 0, 0, null, 500, 700))
        t("drag #3 to 50%", AgentText.Cmd.Slide(3, "50"))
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
        // A long prompt with line breaks stays one typed text.
        val ml = AgentText.Lines()
        val mlGot = ml.feed("type #5 \"You are a travel planner.\nPlan 3 days in Dapoli.") + ml.feed("\nIncl") + ml.feed("ude beaches.\" enter\ntap #9\n") + ml.flush()
        if (mlGot.size != 2 || AgentText.parse(mlGot[0]) != AgentText.Cmd.Type(5, "You are a travel planner.\nPlan 3 days in Dapoli.\nInclude beaches.", true))
            out.add("[agent] multi-line type: $mlGot -> ${mlGot.map { AgentText.parse(it) }}")
        if (AgentText.parse("I will now tap the button") !is AgentText.Cmd.Unknown) out.add("[agent] prose must not become an action")
        val labels = AgentText.labels("Active app: x\n[12] Button: Send | Send message (tap) @900,950\n[3] TextView: Display @500,300")
        if (labels != mapOf(12 to "Send | Send message", 3 to "Display")) out.add("[agent] labels: $labels")
        if (!AgentText.changesScreen(AgentText.Cmd.Type(1, "x", true)) || AgentText.changesScreen(AgentText.Cmd.Type(1, "x", false))) out.add("[agent] changesScreen")
        return out
    }

    /** Vajra's own settings by voice (hands-free: no settings screen needed). */
    fun settingsChecks(): List<String> {
        val out = ArrayList<String>()
        fun t(c: String, name: String, on: Boolean) {
            val cmd = Rules.everyday(c)
            if (cmd?.kind != "vajra_setting" || cmd["name"] != name || cmd["on"] != on.toString()) out.add("[settings] \"$c\" -> ${cmd?.kind} ${cmd?.let { it["name"] + "/" + it["on"] }}")
        }
        t("turn on wake word", "wakeword", true)
        t("turn off hands free", "handsfree", false)
        t("switch off vajra live", "live", false)
        t("live mode on", "live", true)
        t("stop reading answers aloud", "speak", false)
        t("turn on asking before sending", "confirmsend", true)
        t("turn off ai hearing", "aiears", false)
        t("disable team mode", "team", false)
        if (Rules.everyday("turn on swarm mode")?.kind != "swarm") out.add("[settings] swarm toggle still works")
        return out
    }

    /** Vajra Live: the session setup and reading what Gemini's Live API sends. */
    fun recipientChecks(): List<String> {
        val out = ArrayList<String>()
        val book = listOf(RecipientText.Person("NJL Prajwal Bakshi"), RecipientText.Person("Prajwal Shetty"), RecipientText.Person("Rajan Mehta"),
            RecipientText.Person("Raj"), RecipientText.Person("Madhura Prabhu", starred = true), RecipientText.Person("Madhura Prabhu"),
            RecipientText.Person("Amit Kumar"), RecipientText.Person("Sumit Kumar"))
        fun pick(s: String) = RecipientText.pick(s, book)
        // A misheard name is matched but always asked about ("Rajwal" for Prajwal), never sent blind.
        pick("rajwal").let { if (it == null || it.sure || !it.best.contains("Prajwal")) out.add("[recipient] rajwal -> $it") }
        // Two people with the same first name: never a silent guess.
        pick("prajwal").let { if (it == null || it.sure || it.others.isEmpty()) out.add("[recipient] prajwal must ask: $it") }
        // The whole name said: sure.
        pick("prajwal shetty").let { if (it?.best != "Prajwal Shetty" || !it.sure) out.add("[recipient] prajwal shetty -> $it") }
        // One person, one name (several numbers count once): sure.
        pick("madhura").let { if (it?.best != "Madhura Prabhu" || !it.sure) out.add("[recipient] madhura -> $it") }
        // "raj" is Raj, not Rajan; nobody close -> null.
        pick("raj").let { if (it?.best != "Raj" || !it.sure) out.add("[recipient] raj -> $it") }
        if (pick("zubin") != null) out.add("[recipient] zubin matched someone")
        // Amit vs Sumit Kumar: "kumar" alone must ask.
        pick("kumar").let { if (it == null || it.sure) out.add("[recipient] kumar must ask: $it") }
        // The chat that opened must be that person's.
        if (RecipientText.titleMatches(listOf("NJL Prajwal Bakshi", "online"), "NJL Prajwal Bakshi", "+91 98200 11223") != true) out.add("[recipient] title same person")
        if (RecipientText.titleMatches(listOf("Rajan Mehta", "last seen today"), "NJL Prajwal Bakshi", "+91 98200 11223") != false) out.add("[recipient] title other person")
        if (RecipientText.titleMatches(listOf("+91 98200 11223"), "NJL Prajwal Bakshi", "098200 11223") != true) out.add("[recipient] title by number")
        if (RecipientText.titleMatches(emptyList(), "X", null) != null) out.add("[recipient] no title = unknown")
        // Live's note never ends up inside the message, and your own words are kept.
        val (task, words) = RecipientText.splitExact("Send a message to Rajwal saying hi\n(Your exact words: \"send a message to prajwal saying hi\")")
        if (task != "Send a message to Rajwal saying hi" || words != "send a message to prajwal saying hi") out.add("[recipient] splitExact: $task / $words")
        // Live is told the saved names, so it writes the person as saved.
        if (!LiveText.setup("m", null, listOf("NJL Prajwal Bakshi")).contains("NJL Prajwal Bakshi")) out.add("[recipient] live setup lacks names")
        // Acting while you talk never sends, calls or picks a person before you've finished.
        for (said in listOf("send a message to prajwal saying hi and then open youtube and play", "call prajwal and then turn on dark mode now",
                "message madhura that i am late and set an alarm for 7 and"))
            if (ReactiveText.runnable(said, 0).isNotEmpty()) out.add("[recipient] acted early on: $said -> ${ReactiveText.runnable(said, 0)}")
        return out
    }

    fun liveChecks(): List<String> {
        val out = ArrayList<String>()
        val setup = LiveText.setup("gemini-4-live", null)
        for (want in listOf("\"models/gemini-4-live\"", "\"AUDIO\"", "\"do_task\"", "\"inputAudioTranscription\"", "\"sessionResumption\""))
            if (!setup.contains(want)) out.add("[live] setup lacks $want")
        // The voice only hands tasks over: it has no tap/type tools of its own any more.
        if (setup.contains("\"tap\"") || setup.contains("\"type_text\"")) out.add("[live] the voice still has screen tools")
        val ev = LiveText.read("""{"serverContent":{"inputTranscription":{"text":"open youtube"},"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"AAAA"}}]},"turnComplete":true}}""")
        if (ev != listOf(LiveText.Event.Heard("open youtube"), LiveText.Event.Speech("AAAA"), LiveText.Event.TurnDone)) out.add("[live] read content: $ev")
        val tc = LiveText.read("""{"toolCall":{"functionCalls":[{"id":"c1","name":"do_task","args":{"task":"send Madhura the Dapoli route on WhatsApp"}}]}}""")
        val call = (tc.firstOrNull() as? LiveText.Event.Tools)?.calls?.firstOrNull()
        if (call?.name != "do_task" || call.args.optString("task") != "send Madhura the Dapoli route on WhatsApp") out.add("[live] do_task call: $call")
        if (LiveText.read("""{"setupComplete":{}}""") != listOf(LiveText.Event.Ready)) out.add("[live] setup complete")
        if (LiveText.read("""{"serverContent":{"interrupted":true}}""") != listOf(LiveText.Event.Interrupted)) out.add("[live] interrupted")
        if (LiveText.read("""{"sessionResumptionUpdate":{"newHandle":"h9","resumable":true}}""") != listOf(LiveText.Event.Handle("h9"))) out.add("[live] handle")
        if (!LiveText.safeUrl("https://www.google.com/maps/dir/?api=1&destination=Dapoli") || LiveText.safeUrl("upi://pay?am=5") ||
            LiveText.safeUrl("https://wa.me/91999?text=hi") || LiveText.safeUrl("https://shop.in/x?amount=500")) out.add("[live] safe links")
        val resp = LiveText.toolResponse(listOf(LiveText.Result("c1", "do_task", "Task finished. Result: Sent.")))
        if (!resp.contains("\"functionResponses\"") || !resp.contains("\"c1\"")) out.add("[live] tool response $resp")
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
        // Commands are never typed as dictation into a focused box (Agent.quickFallback): "erase it" was typed into Chrome.
        for (cmdSaid in listOf("erase it", "undo", "drag the box to the right", "rub out the eyes", "colour the petals red", "long press the photo", "make it bigger"))
            if (!Intents.startsWithAction(cmdSaid)) out.add("[dictation] \"$cmdSaid\" is a command, not words to type")
        // Grammar: action, object, where/how, words (direct or reported).
        fun gr(said: String, op: Grammar.Op, obj: String? = null, words: String? = null, speech: Grammar.Speech? = null, mod: String? = null) {
            val p = Grammar.parse(said)
            if (p == null || p.op != op || (obj != null && !p.obj.equals(obj, true)) || (words != null && !p.words.equals(words, true)) ||
                (speech != null && p.speech != speech) || (mod != null && p.mods.none { it.contains(mod, true) })) out.add("[grammar] \"$said\" -> ${p?.describe()}")
        }
        gr("erase the drawing", Grammar.Op.ERASE, obj = "the drawing", words = "")
        gr("erase it", Grammar.Op.ERASE, obj = "it")
        gr("drag the box to the bin", Grammar.Op.DRAG, obj = "the box", mod = "to the bin")
        gr("move the arrow up a little", Grammar.Op.DRAG, mod = "up")
        gr("long press the last message", Grammar.Op.LONG_PRESS, obj = "the last message")
        gr("swipe left twice", Grammar.Op.SWIPE, mod = "twice")
        gr("type hello world in the search box", Grammar.Op.TYPE, words = "hello world", mod = "search box")
        gr("type \"see you at 6\"", Grammar.Op.TYPE, words = "see you at 6", speech = Grammar.Speech.DIRECT)
        gr("tell Rahul that he should bring the charger", Grammar.Op.SEND, obj = "Rahul", speech = Grammar.Speech.INDIRECT)
        gr("tell Rahul that I'm running late", Grammar.Op.SEND, words = "I'm running late", speech = Grammar.Speech.DIRECT)
        gr("message Priya saying lunch at 1", Grammar.Op.SEND, obj = "Priya", words = "lunch at 1", speech = Grammar.Speech.DIRECT)
        gr("ask mom if dinner is ready", Grammar.Op.SEND, obj = "mom", speech = Grammar.Speech.INDIRECT)
        gr("isko mita do", Grammar.Op.ERASE, obj = "this")
        gr("is file ko downloads mein le jao", Grammar.Op.DRAG, obj = "this file", mod = "downloads")
        gr("is message ko lamba dabao", Grammar.Op.LONG_PRESS, obj = "this message")
        gr("isko delete karo", Grammar.Op.DELETE, obj = "this")
        gr("ise bada karo", Grammar.Op.RESIZE)
        if (Grammar.parse("erase it")?.gesture != true || Grammar.parse("type hello")?.gesture != false) out.add("[grammar] gesture vs typing")
        if (Grammar.parse("I'm on my way") != null) out.add("[grammar] dictated words have no verb: they can still be typed")
        // Private log upload: what may leave the phone.
        fun lg(line: String, bad: String) { val c = LogText.clean(line); if (c != null && c.contains(bad, true)) out.add("[log] \"$line\" -> $c") }
        lg("Skill: message \"Rahul\" on whatsapp about: I'll be late", "late")
        lg("Sent to Rahul: running 10 minutes late", "running")
        lg("Agent: type #4 \"my secret note\" -> typed", "secret note")
        lg("skill:message(name=mom, channel=whatsapp, what=reached home)", "reached")
        lg("send sms to 9876543210 saying hi", "9876543210")
        lg("email harshad.p@example.com", "example.com")
        lg("pay rahul@okaxis 500", "okaxis")
        lg("key AIzaSyA1234567890abcdefghijklmnopqrstuv", "AIza")
        if (LogText.clean("PinVoice: heard the pin 4 digits") != null) out.add("[log] a line about a PIN must stay on the phone")
        if (LogText.clean("Agent: tap #3 -> tapped \"Open\"") != "Agent: tap #3 -> tapped \"Open\"") out.add("[log] ordinary lines stay")
        if (LogText.repo("https://github.com/harshad/vajra-logs") != "harshad/vajra-logs" || LogText.repo("not a repo") != null) out.add("[log] repo")
        val picked = EarsText.pickNames(List(100) { "Friend $it" }, List(100) { "App $it" }, 60)
        if (picked.size != 60 || picked.count { it.startsWith("Friend") } != 30 || picked[0] != "Friend 0") out.add("[ears] hint names: contacts and apps take turns: ${picked.take(4)}")
        if (EarsText.pickNames(emptyList(), listOf("WhatsApp", "WhatsApp", "x"), 60) != listOf("WhatsApp")) out.add("[ears] hint names: no repeats or one-letter names")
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
        dir("find the best route to dapoli and send it to madhura", true, false, false, 22.0, EarsText.Verdict.ACCEPT)
        dir("we should have gone to dapoli last year", true, false, false, 12.0, EarsText.Verdict.IGNORE)
        if (EarsText.clean("Text on WhatsApp to Prajwal Bakshi that it went excellent.", h) != "Text on WhatsApp to Prajwal Bakshi that it went excellent") out.add("[ears] clean")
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
        // One AI: when to also ask its lighter model.
        if (ConductorText.selfFastDelayMs(c("g", 80, true)) != 6000L) out.add("[conductor] lighter model: nothing known -> 6 s")
        val slow = (1..6).fold(R) { acc, _ -> acc.addFirst(9000) }
        if (ConductorText.selfFastDelayMs(c("g", 80, true, slow)) != 2500L) out.add("[conductor] lighter model: slow strong model -> 2.5 s")
        val quick = (1..6).fold(R) { acc, _ -> acc.addFirst(1500) }
        if (ConductorText.selfFastDelayMs(c("g", 80, true, quick)) !in 2500L..3000L) out.add("[conductor] lighter model: quick strong model -> its p90, at least 2.5 s")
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
    } + planTextChecks() + swarmChecks() + recentChecks() + agentChecks() + toolChecks() + conductorChecks() + earsChecks() + liveChecks() + settingsChecks() + recipientChecks() + (if (Rules.diagramChain("an online shopping system") == null) emptyList() else listOf("[diagram] a description must not be read as boxes")) +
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
