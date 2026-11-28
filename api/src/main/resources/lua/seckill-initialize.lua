-- Initialize only missing stock; never replace a worker's concurrent reservation.
if redis.call('HEXISTS', KEYS[1], 'stock') == 0 then
    redis.call('HSET', KEYS[1], 'stock', ARGV[1])
    redis.call('PEXPIRE', KEYS[1], ARGV[2])
end
return tonumber(redis.call('HGET', KEYS[1], 'stock'))
