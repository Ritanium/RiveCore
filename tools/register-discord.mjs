// Run manually on a trusted administration host. Only registers the guild's /rive command.
import {env,argv} from 'node:process'
const command = {
  name:'rive',description:'Request a linked RiveCore action',type:1,
  options:[
    {name:'action',description:'Choose an action',type:3,required:true,
      choices:['link','lookup','status','roles','staffchat','warn','tempban','tempmute'].map(value=>({name:value,value}))},
    {name:'input',description:'Link code, player UUID, chat text or UUID followed by duration and reason',type:3,max_length:500}
  ]
}
if (argv[2] === '--preview') {
  console.log(JSON.stringify(command,null,2))
  process.exit(0)
}
if (argv[2] !== '--register') throw Error('Pass --preview or --register')
const {RIVE_DISCORD_APPLICATION:app,RIVE_DISCORD_GUILD:guild,RIVE_DISCORD_BOT:token}=env
if (![app,guild].every(v=>/^[1-9][0-9]{15,19}$/.test(v??'')) || !/^[a-zA-Z0-9._-]{24,256}$/.test(token??'')) {
  throw Error('Check the application ID, guild ID and bot token in the environment')
}
const response=await fetch('https://discord.com/api/v10/applications/'+app+'/guilds/'+guild+'/commands',{
  method:'POST',redirect:'error',signal:AbortSignal.timeout(8000),body:JSON.stringify(command),
  headers:{Authorization:'Bot '+token,'Content-Type':'application/json'}
})
if (!response.ok) throw Error('Discord registration failed with HTTP status '+response.status)
console.log('Registered /rive for the configured guild.')
