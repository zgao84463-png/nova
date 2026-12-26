// Local fixture browser verification; never connects to production APIs.
const { chromium }=require(process.env.PLAYWRIGHT_MODULE||'playwright')
const assert=require('node:assert/strict'),fs=require('node:fs'),path=require('node:path')
async function main(){
 const out=path.resolve(__dirname,'../../deploy/operator-management-update');fs.mkdirSync(out,{recursive:true})
 const browser=await chromium.launch({channel:'chrome',headless:true})
 const errors=[],calls=[],writes=[];let role='',accounts=[{id:1,name:'Alex Chen',username:'buyer.alex',enabled:true,linkCount:1,last_login:null},{id:2,name:'Morgan Li',username:'buyer.morgan',enabled:false,linkCount:0,last_login:null}]
 const link={id:101,name:'Dragon campaign',traffic_id:'tfixture',platform:'facebook',account:'Campaign A',operator_id:1,operator_name:'Alex Chen',drama_id:25,episode:1,enabled:true,url:'https://example.test/?traffic_id=tfixture',macros:'campaign_id={{campaign.id}}'}
 const options={links:[link],operators:[{name:'Alex Chen'}],accounts:[{name:'Campaign A'}],currencies:[],dramas:[{id:25,title:'Dragon Son',name:'Dragon Son'}],products:[]}
 const pageResult=(items,url)=>{let size=+(url.searchParams.get('size')||20),page=+(url.searchParams.get('page')||1);return{items:items.slice((page-1)*size,page*size),page,size,total:items.length}}
 const summary={visits:88,visitors:66,views:55,viewers:45,registrations:10,paywalls:20,paywallUsers:15,orders:8,checkoutUsers:7,paidOrders:5,paidUsers:4,revenueMinor:9995,realRevenueMinor:9995,realOrders:5,mockRevenueMinor:0,mockOrders:0,coinOrders:5,timeOrders:0}
 const context=await browser.newContext({viewport:{width:1440,height:1000}}),page=await context.newPage();page.on('pageerror',e=>errors.push(e.message))
 await context.route('**/api/**',async route=>{
   const r=route.request(),url=new URL(r.url()),p=url.pathname;calls.push(p);let data={}
   if(p==='/api/auth/csrf')data={token:'fixture'}
   else if(p==='/api/admin/login'){const value=r.postDataJSON();role=value.username==='buyer.alex'?'OPERATOR':'ADMIN';writes.push({p,value});data={}}
   else if(p==='/api/admin/logout'){role='';data={}}
   else if(p==='/api/admin/me')data={admin:role==='ADMIN',role,operator:role==='OPERATOR'?accounts[0]:null}
   else if(p==='/api/admin/dramas')data=[{id:25,title:'Dragon Son',en:'Dragon Son',episodes:[]}]
   else if(p==='/api/admin/tags')data={genres:[],tags:[]}
   else if(p==='/api/admin/taxonomy'||p==='/api/admin/jobs')data=[]
   else if(p==='/api/admin/overview')data={dramaCount:1,episodeCount:4,activeJobs:0}
   else if(p==='/api/admin/traffic/options')data={operators:accounts,products:[],pixels:[]}
   else if(p==='/api/admin/operators'){
     if(r.method()==='POST'){const value=r.postDataJSON();writes.push({p,value});accounts.push({...value,id:3,linkCount:0});data={}}
     else {let rows=accounts;if(url.searchParams.get('q'))rows=rows.filter(a=>(a.name+a.username).includes(url.searchParams.get('q')));data=pageResult(rows,url)}
   }else if(/^\/api\/admin\/operators\/\d+$/.test(p)){writes.push({p,value:r.postDataJSON()});data={}}
   else if(p==='/api/admin/operators/links'||p==='/api/admin/operator/links')data=pageResult([link],url)
   else if(p==='/api/admin/operators/links/101'){writes.push({p,value:r.postDataJSON()});data={}}
   else if(p.endsWith('/analytics/options'))data=options
   else if(p.endsWith('/analytics/report')){if(role==='ADMIN')assert.equal(url.searchParams.get('operatorId'),'1');data={summary,trend:[],delivery:[{status:'SENT',total:8}],currency:'USD',mockIncluded:false}}
   else if(p.endsWith('/analytics/groups'))data=pageResult([{...summary,dimensionId:'101',label:'Dragon campaign',sent:8,failed:0}],url)
   else if(p.endsWith('/analytics/details'))data=pageResult([],url)
   else throw Error('Unexpected API '+p)
   if(r.method()!=='GET')assert.equal(r.headers()['x-xsrf-token'],'fixture')
   await route.fulfill({json:{code:0,data}})
 })
 await page.goto('http://127.0.0.1:4174/admin/operators',{waitUntil:'networkidle'})
 await page.getByPlaceholder('管理员或投手账号').fill('administrator');await page.getByPlaceholder('请输入登录密码').fill('fixture-password');await page.getByRole('button',{name:'登录工作空间'}).click()
 await page.getByRole('heading',{name:'投手工作台',exact:true}).waitFor()
 assert.equal(await page.getByRole('button',{name:'查看数据',exact:true}).count(),2)
 await page.getByRole('button',{name:'新增投手',exact:true}).click();const dialog=page.getByRole('dialog',{name:'投手账号'})
 await dialog.getByLabel('投手名称').fill('Taylor');await dialog.getByLabel('登录账号').fill('buyer.taylor');await dialog.getByLabel('登录密码').fill('fixture-password');await dialog.getByRole('button',{name:'保存',exact:true}).click();await page.getByText('Taylor',{exact:true}).waitFor()
 assert.equal(writes.at(-1).value.username,'buyer.taylor')
 await page.getByRole('button',{name:'查看数据',exact:true}).first().click();await page.getByText('99.95',{exact:false}).first().waitFor();assert.equal(await page.getByText('88',{exact:true}).first().isVisible(),true)
 await page.screenshot({path:path.join(out,'admin-operator-data.png'),fullPage:true})
 await page.getByRole('button',{name:'链接归属',exact:true}).click();await page.getByLabel('归属投手',{exact:true}).selectOption('2');await page.getByText('链接归属已更新',{exact:false}).waitFor();assert.equal(writes.at(-1).value.operatorId,2)
 await page.getByRole('button',{name:'投手账号',exact:true}).click();await page.getByRole('button',{name:'编辑 / 重置密码'}).first().click();await dialog.getByLabel('新密码（留空保留原密码）').fill('reset-password-123');await dialog.getByRole('button',{name:'保存',exact:true}).click();await page.getByText('投手账号已保存').waitFor();assert.equal(writes.at(-1).value.password,'reset-password-123')
 await page.getByRole('button',{name:'停用',exact:true}).first().click();await page.getByText('已停用，现有会话立即失效').waitFor();assert.equal(writes.at(-1).value.enabled,false)
 await page.getByRole('button',{name:'退出登录'}).click()
 calls.length=0;await page.getByPlaceholder('管理员或投手账号').fill('buyer.alex');await page.getByPlaceholder('请输入登录密码').fill('fixture-password');await page.getByRole('button',{name:'登录工作空间'}).click();await page.getByRole('heading',{name:'我的推广链接',exact:true}).waitFor();await page.getByText('88',{exact:true}).first().waitFor()
 assert.equal(await page.locator('.studio-nav button').count(),1)
 assert.equal(await page.getByRole('button',{name:'投手管理',exact:true}).count(),0)
 assert.equal(await page.getByRole('button',{name:'订单管理',exact:true}).count(),0)
 assert.equal(await page.locator('.admin-stats').count(),0)
 assert.ok(!calls.some(p=>['/api/admin/dramas','/api/admin/jobs','/api/admin/overview','/api/admin/traffic/options'].includes(p)))
 assert.ok(calls.includes('/api/admin/operator/analytics/report'))
 await page.screenshot({path:path.join(out,'operator-dashboard.png'),fullPage:true})
 await page.reload({waitUntil:'networkidle'});await page.getByRole('heading',{name:'我的推广链接',exact:true}).waitFor();assert.ok(page.url().endsWith('/admin/my-traffic'))
 await page.getByRole('button',{name:'退出登录'}).click();await page.getByRole('heading',{name:'后台登录',exact:true}).waitFor()
 assert.deepEqual(errors,[])
 fs.writeFileSync(path.join(out,'browser-tests.json'),JSON.stringify({status:'passed',checks:23,consoleErrors:errors,scope:'Local mocked API only; account creation, link assignment, password reset, disable, administrator data filter, operator navigation and requests, reload and logout.'},null,2))
 await browser.close();console.log('Operator browser checks passed (23).')
}
main().catch(e=>{console.error(e);process.exit(1)})
