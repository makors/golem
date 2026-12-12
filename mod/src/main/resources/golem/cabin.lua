-- One job per invocation. The world is the checkpoint, so restarts need no saved cursor.
local function point(p)
  assert(type(p)=="table" and #p==3, "expected {x,y,z}")
  for _,v in ipairs(p) do assert(type(v)=="number" and v==math.floor(v), "integer coordinates required") end
  return {x=p[1],y=p[2],z=p[3]}
end
local function at(b) return b.x..","..b.y..","..b.z end
local function add(t,k,n) t[k]=(t[k] or 0)+n end
local function summary(t)
  local list={}
  for k,n in pairs(t) do if n>0 then list[#list+1]=k.."="..n end end
  table.sort(list)
  return table.concat(list,", ")
end

local function blueprint(o)
  assert(o.blueprint=="cabin","unknown blueprint")
  local base=point(o.origin)
  local w,d=o.width or 7,o.depth or 9
  assert(w>=5 and w<=11 and w%2==1 and d>=5 and d<=15 and d%2==1,"odd width 5..11 and depth 5..15")
  local m={ramp="dirt",floor="cobblestone",frame="oak_log",walls="oak_planks",window="glass",door="oak_door",roof="spruce_stairs"}
  for k,v in pairs(o.materials or {}) do
    assert(k~="ramp" and m[k] and type(v)=="string" and v:match("^[a-z0-9_]+$") and v~="air","invalid material "..k)
    m[k]=v
  end
  assert(m.roof:match("_stairs$") and m.door:match("_door$"),"roof needs stairs and entrance needs a door")
  local plan={}
  local function put(x,y,z,k,facing)
    plan[#plan+1]={x=base.x+x,y=base.y+y,z=base.z+z,item=m[k],kind=k,facing=facing}
  end
  local mid,front=(w-1)/2,(d-1)/2
  for z=d-1,0,-1 do for x=0,w-1 do put(x,0,z,"floor") end end
  for y=1,3 do
    for x=0,w-1 do for z=0,d-1 do
      local endWall=z==0 or z==d-1
      local side=x==0 or x==w-1
      if endWall and side then put(x,y,z,"frame")
      elseif x==w-1 and z==front and y<3 then
        if y==1 then put(x,y,z,"door") else put(x,y,z,"upper") end
      elseif endWall or side then
        local window=(endWall and x==mid) or (side and (z==1 or z==d-2))
        put(x,y,z,y==2 and window and "window" or "walls")
      end
    end end
  end
  -- Optional construction ramp outside the northwest corner. Only remove our own dirt.
  if o.ramp then
    for z=-5,-1 do for y=0,z+5 do put(-1,y,z,"ramp") end end
  end
  -- Solid ceiling and successively narrower courses support every stair from below.
  for r=0,mid do
    for z=d-1,0,-1 do for x=r,w-1-r do put(x,4+r,z,"walls") end end
    if r==0 then
      for z=0,d-1 do put(-1,4,z,"walls"); put(w,4,z,"walls") end
    end
    if r<mid then
      for z=0,d-1 do put(r,5+r,z,"roof","east") end
      for z=d-1,0,-1 do put(w-1-r,5+r,z,"roof","west") end
    end
  end
  return plan,m,base,w,d
end

return function(o)
  if o.ramp==nil then o.ramp=true end
  local plan,m,base,w,d=blueprint(o)
  local chest=o.supply and point(o.supply)
  local tablePos=o.crafting_table and point(o.crafting_table)
  local grove=o.grove and point(o.grove)
  local need,blocked,missing={},0,0
  local first,phase,i=nil,"scan",1
  local placedRamp={}
  local rampCount=o.ramp and 15 or 0
  local rampNeed,rampBlocked=0,0
  local function inspect(b)
    local s=blockInfo(b)
    if not s then return "unknown" end
    if s.block=="air" or s.block=="cave_air" then return "empty" end
    if b.kind=="upper" then return s.block==m.door and s.half=="upper" and "ok" or s.block end
    if s.block~=b.item then return s.block end
    if b.facing and (s.facing~=b.facing or s.half~="bottom") then return "wrong stair orientation" end
    if b.kind=="door" and (s.half~="lower" or (s.facing~="east" and s.facing~="west")) then return "wrong door alignment" end
    return "ok"
  end
  local function deficits()
    local t={}
    for item,n in pairs(need) do t[item]=math.max(0,n-count(item)) end
    return t
  end
  local function scan()
    for _=1,24 do
      local b=plan[i]
      if not b then
        local total=#plan-rampCount
        local msg=(total-missing-blocked).."/"..total.." verified, blocked="..blocked
        if missing>0 and rampBlocked>0 then
          msg=msg..", ramp blocked="..rampBlocked
          blocked=blocked+rampBlocked
        end
        if missing>0 and rampNeed>0 then add(need,"dirt",rampNeed) end
        if first then msg=msg.." ("..first..")" end
        if phase=="verify" then
          if missing+blocked>0 then fail(msg..", missing="..summary(need)) end
          done(msg)
        end
        if o.preview then done(msg..", remaining="..summary(need)..", short="..summary(deficits())) end
        if blocked>0 then fail(msg) end
        if missing==0 then done(msg) end
        log(msg)
        phase=chest and "fetch" or "prepare"
        i=1
        return
      end
      local result=inspect(b)
      if b.kind=="ramp" then
        if phase=="scan" and result=="empty" then rampNeed=rampNeed+1
        elseif phase=="scan" and result~="ok" then first=first or (at(b).." "..result); rampBlocked=rampBlocked+1 end
      elseif result=="empty" and (b.kind~="upper" or inspect({x=b.x,y=b.y-1,z=b.z,kind="door",item=m.door})=="empty") then
        missing=missing+1
        if b.item then add(need,b.item,1) end
      elseif result~="ok" then
        first=first or (at(b).." "..result)
        blocked=blocked+1
      end
      i=i+1
    end
  end

  local wait,attempts=0,0
  local function approach(b)
    if canReach(b) then return true end
    attempts=attempts+1
    if attempts>3 then fail("cannot reach "..at(b)) end
    local ok,why=walkNear(b)
    if not ok then fail(tostring(why)) end
    return false
  end
  local function fetch()
    if phase=="fetch" then
      if not approach(chest) then return end
      local ok,why=openContainer(chest)
      if not ok then fail(tostring(why)) end
      phase="withdraw"
      return
    end
    for item,n in pairs(deficits()) do
      if n>0 then containerTake(item,n) end
    end
    -- Withdraw ingredients only for the wooden pieces still short after taking finished blocks.
    local ingredients={}
    for item,n in pairs(deficits()) do
      local wood=item:match("^(.*)_stairs$") or item:match("^(.*)_door$")
      if wood and n>0 then
        add(ingredients,wood.."_planks",6*math.ceil(n/(item:match("_stairs$") and 4 or 3)))
      end
    end
    for planks,n in pairs(ingredients) do
      local extra=n-math.max(0,count(planks)-(need[planks] or 0))
      if extra>0 then containerTake(planks,extra) end
    end
    for item,n in pairs(need) do if item:match("_planks$") then add(ingredients,item,n) end end
    for planks,n in pairs(ingredients) do
      local logs=planks:gsub("_planks$","_log")
      local extra=math.ceil(math.max(0,n-count(planks))/4)-math.max(0,count(logs)-(need[logs] or 0))
      if extra>0 then containerTake(logs,extra) end
    end
    closeContainer()
    phase,wait,attempts="prepare",3,0
  end

  -- Only cut designated logs outside the footprint, never dig down or remove blockers.
  local target,skipped=nil,{}
  local function gather(item)
    if not grove then fail("supply "..summary(deficits()).." or designate a grove for "..item) end
    local p=self()
    for _,drop in ipairs(items(5)) do
      if drop.item==item and drop.dist>1 and attempts<3 then
        attempts=attempts+1
        if walkTo(drop,0.5) then return end
      end
    end
    if target and blockAt(target)~=item then target=nil end
    if not target then
      for _,b in ipairs(findBlocks(item,24,128)) do
        if math.abs(b.x-grove.x)<=5 and math.abs(b.z-grove.z)<=5 and math.abs(b.y-grove.y)<=5
          and (b.x<base.x or b.x>=base.x+w or b.z<base.z or b.z>=base.z+d)
          and not skipped[at(b)] and b.y>=p.by and b.y<=p.by+4 then target=b; break end
      end
    end
    if not target then fail("no reachable "..item.." in grove; short "..summary(deficits())) end
    if not canReach(target) then
      attempts=attempts+1
      if attempts<=3 and walkNear(target) then return end
    elseif target.y>=p.by and blockAt(target)==item then
      if count("#axes")>0 then equip("#axes") end
      if mine(target) then target=nil; wait=4; attempts=0; return end
    end
    skipped[at(target)]=true
    target=nil
    attempts=0
  end

  local function prepare()
    local short=deficits()
    local plankNeed={}
    local recipe
    for item,n in pairs(short) do
      if n>0 then
        if item:match("_planks$") then add(plankNeed,item,n)
        elseif item:match("_stairs$") or item:match("_door$") then
          local wood=item:match("^(.*)_stairs$") or item:match("^(.*)_door$")
          local planks=wood.."_planks"
          local amount=6*math.ceil(n/(item:match("_stairs$") and 4 or 3))
          add(plankNeed,planks,amount)
          recipe=recipe or {item,n}
        elseif not item:match("_log$") then fail("supply "..summary(short)) end
      end
    end
    for planks,n in pairs(plankNeed) do
      local required=n-math.max(0,count(planks)-(need[planks] or 0))
      if required>0 then
        local logItem=planks:gsub("_planks$","_log")
        if count(logItem)-(need[logItem] or 0)<math.ceil(required/4) then gather(logItem); return end
        local ok,why=craft(planks,math.min(required,64))
        if not ok then fail(tostring(why)) end
        wait=3
        return
      end
    end
    for item,n in pairs(short) do if n>0 and item:match("_log$") then gather(item); return end end
    if recipe then
      if tablePos and not approach(tablePos) then return end
      local ok,why=craft(recipe[1],math.min(64,recipe[2]))
      if not ok then fail(tostring(why)) end
      wait=3
      return
    end
    phase="place"
  end

  local offsets={{-1,0},{1,0},{0,-1},{0,1},{-2,0},{2,0},{0,-2},{0,2},{-1,-1},{1,1},{-1,1},{1,-1}}
  local candidate,tries,pass=0,0,1
  local retry={}
  local function nextCell()
    i=i+1
    candidate,tries=0,0
  end
  local function reposition(b,why)
    for _=1,24 do
      candidate=candidate+1
      local offset=offsets[math.ceil(candidate/6)]
      if not offset then
        if pass==2 then fail("need access or support at "..at(b)..": "..tostring(why)) end
        retry[#retry+1]=b
        nextCell()
        return
      end
      local dx,dz=offset[1],offset[2]
      local x,y,z=b.x+dx,b.y+1-(candidate-1)%6,b.z+dz
      if (not b.facing or (dz==0 and (dx<0)==(b.facing=="east") and y>=b.y))
        and standable(x,y,z) and walkTo(x,y,z,0.5) then return end
    end
  end
  local function placeNext()
    local cells=pass==1 and plan or retry
    for _=1,20 do
      local b=cells[i]
      if not b then
        if pass==1 and #retry>0 then pass,i=2,1; log("retrying "..#retry); return end
        phase,i,missing,need="cleanup",1,0,{}
        return
      end
      local result=inspect(b)
      if result=="ok" then nextCell()
      elseif result~="empty" or not b.item then fail(at(b).." expected "..(b.item or m.door)..", found "..result)
      else
        local p=self()
        local side=b.kind=="door" and (math.abs(p.z-b.z-0.5)>0.55 or math.abs(p.x-b.x-0.5)<0.6)
          or b.facing and ((p.x<b.x+0.5)~=(b.facing=="east") or math.abs(p.z-b.z-0.5)>0.55 or p.y<b.y-0.55)
        if side or not canReach(b) or (p.bx==b.x and p.bz==b.z and (p.by==b.y or p.by+1==b.y)) then
          reposition(b,"out of reach"); return
        end
        if count(b.item)==0 then fail("restock "..b.item.." at "..at(b)) end
        local ok,why=place(b,b.item)
        if ok then
          if b.kind=="ramp" then placedRamp[#placedRamp+1]=b end
          tries=tries+1
          if tries>=3 then fail("placement did not persist at "..at(b)) end
          wait=3
        else reposition(b,why) end
        return
      end
    end
  end
  local function cleanup()
    local b=placedRamp[#placedRamp]
    if not b then phase="verify"; return end
    local p=self()
    if p.y>base.y+1.1 or not canReach(b) or (p.bx==b.x and p.bz==b.z) then
      attempts=attempts+1
      if attempts>5 then fail("descend and remove temporary ramp near "..at(b)) end
      for y=base.y+1,base.y,-1 do
        if standable(b.x-1,y,b.z) and walkTo(b.x-1,y,b.z,0.5) then return end
      end
      fail("no landing beside ramp at "..at(b))
    end
    if inspect(b)=="ok" then
      local ok,why=mine(b)
      if not ok then fail("remove ramp at "..at(b)..": "..tostring(why)) end
    end
    attempts=0
    table.remove(placedRamp)
  end
  onJobDone(function(kind,ok,why)
    if not ok and kind~="walk" then fail(kind..": "..tostring(why)) end
  end)
  onHurt(function() fail("hurt; secure the area and resume") end)
  local ticks=0
  onTick(function()
    ticks=ticks+1
    if ticks>24000 then fail("time limit; run the same plan to resume") end
    if busy() then return end
    if wait>0 then wait=wait-1; return end
    if phase=="scan" or phase=="verify" then scan()
    elseif self().health<=6 then fail("heal before building")
    elseif phase=="fetch" or phase=="withdraw" then fetch()
    elseif phase=="prepare" then prepare()
    elseif phase=="cleanup" then cleanup()
    else placeNext() end
  end)
end
