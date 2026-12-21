// Metro 0.83 accepts paths or buffers. image-size 2 reads bytes only.
const {readFileSync}=require('node:fs')
const {imageSize}=require('image-size-reader')
module.exports=input=>imageSize(typeof input==='string'?readFileSync(input):input)
